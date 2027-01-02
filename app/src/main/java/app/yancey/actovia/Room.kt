package app.yancey.actovia

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.EOFException
import java.util.UUID

internal class Room(private val workspace: Workspace, initial: ThreadRef, fresh: Boolean = false) {
    internal val api = workspace.api
    private val path = if (initial.group) "$GROUPS/${initial.id}" else "chat/${initial.id}"
    private var page: Job? = null
    private var live: Job? = null
    private var reply: Job? = null
    private var activeRun: String? = null
    private var refreshJob: Job? = null
    var loaded by mutableStateOf(fresh)
        private set
    var fresh by mutableStateOf(fresh)
        private set

    var ref by mutableStateOf(initial)
    var lines by mutableStateOf(emptyList<Line>())
        private set
    var olderSources by mutableStateOf(emptyList<SourceLink>())
        private set
    var cursor by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var running by mutableStateOf(false)
        private set
    var approvals by mutableStateOf(emptyList<Approval>())
        private set
    var draft by mutableStateOf("")
    var options by mutableStateOf(Options())
    var image by mutableStateOf<String?>(null)
    var decoding by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun open() {
        if (ref.group) watchGroup()
        if (!busy && !loaded) load()
    }

    fun leave() {
        live?.cancel()
        page?.cancel()
        refreshJob?.cancel()
        if (ref.group) {
            loaded = false
            running = false
        }
    }

    fun load(older: Boolean = false) {
        if (loading || (busy && !ref.group)) return
        val before = if (older) cursor ?: return else null
        page = workspace.launch {
            loading = true
            try {
                val (rows, next, run, sources) = fetch(before)
                lines = if (older) (rows + lines).distinctBy { it.id } else rows
                olderSources = priorSources(sources, lines)
                cursor = next
                loaded = true
                error = null
                if (!older && !ref.group && !busy && run != null) {
                    observeReply(run, null)
                }
            } catch (e: HttpFailure) {
                if (e.status == 401) throw e
                error = workspace.app.problem(e)
            } catch (e: java.io.IOException) {
                error = workspace.app.problem(e)
            } finally {
                loading = false
            }
        }
    }

    private data class Page(val rows: List<Line>, val cursor: String?, val run: String?,
        val sources: List<Pair<String, SourceLink>>)

    private suspend fun fetch(before: String?): Page = withContext(Dispatchers.Default) {
        val route = if (ref.group) "$path/messages/page" else "$path/page"
        val response = api.json(route, query = mapOf("before" to before)) as JSONObject
        val sources = response.optJSONArray("sources").objects().mapNotNull { entry ->
            val run = entry.string("runId") ?: return@mapNotNull null
            sourceLink(entry)?.let { run to it }
        }
        Page(response.getJSONArray("messages").objects().map { Line.parse(it) },
            response.string("olderCursor"), response.string("activeRunId"), sources)
    }

    fun expand(line: Line) = workspace.launch {
        val full = withContext(Dispatchers.Default) {
            Line.parse(api.json("$path/messages/${line.id}") as JSONObject)
        }
        lines = lines.upsert(full)
    }

    fun attach(uri: Uri) = workspace.launch {
        decoding = true
        try {
            image = workspace.jpeg(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = workspace.app.getString(R.string.bad_image)
        } finally {
            decoding = false
        }
    }

    fun answer(request: Approval, allow: Boolean) = workspace.launch {
        if (request !in approvals || request.expires <= System.currentTimeMillis()) return@launch
        api.json("chat/approval", "POST", request.decision(allow))
        approvals = approvals - request
    }

    fun choose(run: String) {
        if (!loaded || busy || loading || ref.group) return
        page = workspace.launch {
            loading = true
            try {
                val result = api.json("$path/choose", "POST", JSONObject().put("runId", run)) as JSONObject
                val attempts = result.getJSONObject("attempts")
                lines = lines.map { row ->
                    if (row.role == "user" && attempts.has(row.id))
                        row.copy(attempt = attempts.string(row.id)) else row
                }
            } finally {
                loading = false
            }
        }
    }

    fun regenerate() {
        if (!loaded || busy || loading || ref.group) return
        val question = lines.visible().lastOrNull { it.role == "user" } ?: return
        page = workspace.launch {
            loading = true
            try {
                // Get the full row on demand, including image and file blocks cut from a page.
                val original = api.json("$path/messages/${question.id}") as JSONObject
                val newId = UUID.randomUUID().toString()
                startReply(question.copy(id = newId, run = newId, attempt = null), null, original)
            } finally {
                loading = false
            }
        }
    }

    fun respond(text: String) {
        if (busy || running || loading || !loaded || ref.group || decoding || image != null ||
            draft.isNotEmpty() || approvals.isNotEmpty()) return
        draft = text
        send()
    }

    fun send() {
        val text = draft.trim()
        if (!loaded || busy || loading || decoding || (text.isEmpty() && image == null)) return
        error = null
        if (ref.group) {
            sendGroup(text)
            return
        }
        val attachment = image
        val line = Line(UUID.randomUUID().toString(), "user", text, pictures = listOfNotNull(attachment))
        draft = ""
        image = null
        startReply(line, attachment, null)
    }

    private fun startReply(line: Line, attachment: String?, original: JSONObject?) {
        error = null
        if (fresh && ref.title.isBlank()) ref = ref.copy(title = line.text.take(80))
        fresh = false
        val payload = turn(ref.id, line, options, attachment, original).put("serverRun", true)
        lines = lines + line
        loaded = true
        observeReply(line.id, payload) {
            lines = lines.filterNot { it.id == line.id }
            if (original == null) {
                draft = line.text
                image = attachment
            }
            if (lines.isEmpty()) fresh = true
        }
    }

    private fun observeReply(run: String, payload: JSONObject?, onRejected: () -> Unit = {}) {
        busy = true
        activeRun = run
        reply = workspace.launch {
            var completed = false
            var received = false
            try {
                var attempt = 0
                while (!completed) {
                    val post = payload != null && attempt == 0
                    try {
                        events(if (post) "chat" else "$path/runs/$run", if (post) payload else null).collect { event ->
                            when (event.string("type")) {
                                "message_update" -> {
                                    received = true
                                    lines = lines.upsert(Line.parse(event.getJSONObject("message"), run))
                                }
                                "title" -> ref = ref.copy(title = event.getString("title"))
                                "notice" -> workspace.note = event.string("message")
                                "approval_required" -> approvals = (approvals + Approval(event)).distinctBy { it.call }
                                "approval_resolved" -> approvals = approvals.filterNot { it.call == event.string("toolCallId") }
                                "error" -> throw HttpFailure(200, null, event.getString("error"))
                                "done" -> {
                                    val current = lines
                                    lines = withContext(Dispatchers.Default) { current.finish(event, run) }
                                    completed = true
                                    if (workspace.background) workspace.alerts.notifyReply()
                                }
                            }
                        }
                        if (!completed) throw EOFException()
                    } catch (e: java.io.IOException) {
                        if (completed) break
                        if (e is HttpFailure || ++attempt > 3) throw e
                        // A transport failure never repeats a send or a tool call.
                        delay(400L shl (attempt - 1))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!received && !completed) onRejected()
                if (e is HttpFailure && e.status == 401) throw e
                error = workspace.app.problem(e)
            } finally {
                activeRun = null
                busy = false
                approvals = emptyList()
                workspace.prune()
            }
            workspace.refresh()
        }
    }

    fun stop() {
        if (ref.group) {
            workspace.launch {
                api.json("$path/interrupt", "POST", JSONObject())
                running = false
                syncGroup()
            }
        } else {
            val run = activeRun ?: return
            val reader = reply
            workspace.launch {
                try {
                    api.json("chat/stop", "POST", JSONObject().put("id", ref.id).put("runId", run))
                } catch (e: HttpFailure) {
                    if (e.status != 404) throw e
                }
                reader?.cancel()
                workspace.refresh()
            }
        }
    }

    private fun events(route: String, body: JSONObject? = null) = channelFlow<JSONObject> {
        api.stream(route, body) { event ->
            if (trySendBlocking(event).isFailure) throw CancellationException()
        }
    }.flowOn(Dispatchers.IO)

    private fun sendGroup(text: String) {
        val question = lines.lastOrNull { it.question != null }?.question
        busy = true
        reply = workspace.launch {
            try {
                if (question != null) {
                    api.json("$path/respond", "POST", JSONObject().put("questionId", question).put("response", text))
                    lines = lines.map { if (it.question == question) it.copy(question = null, options = emptyList()) else it }
                } else {
                    val result = api.json("$path/messages", "POST", JSONObject().put("content", text))
                    lines = lines.upsert(Line.parse(result as JSONObject))
                }
                draft = ""
                workspace.refresh()
                syncGroup()
            } finally {
                busy = false
                workspace.prune()
            }
        }
    }

    // Store snapshots replace live rows, including pending questions and their answers.
    private fun syncGroup() {
        refreshJob?.cancel()
        refreshJob = workspace.launch {
            delay(140)
            val (latest, _) = fetch(null)
            val byId = latest.associateBy { it.id }
            lines = (lines.map { byId[it.id] ?: it } + latest).distinctBy { it.id }
        }
    }

    private fun watchGroup() {
        live?.cancel()
        live = workspace.launch {
            var backoff = 1_000L
            while (currentCoroutineContext().isActive) {
                try {
                    events("$path/sse").collect { event ->
                        if (event.string("conversationId") != ref.id) return@collect
                        backoff = 1_000L
                        val id = event.string("messageId")
                        when (event.string("type")) {
                            "pm_started" -> running = true
                            "pm_ended" -> { running = false; syncGroup() }
                            "message_start" -> if (id != null && lines.none { it.id == id }) {
                                lines = lines + Line(id, event.getString("role"), "")
                            }
                            "message_delta" -> if (id != null) {
                                val item = lines.lastOrNull { it.id == id } ?: Line(id, "pm", "")
                                lines = lines.upsert(item.copy(text = event.getString("delta")))
                            }
                            "message_end", "question_settled", "ask_user" -> syncGroup()
                            "conversation_error" -> error = event.string("error")
                        }
                    }
                } catch (e: java.io.IOException) {
                    if (e is HttpFailure && e.status in setOf(401, 403, 404, 423)) throw e
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000L)
                syncGroup()
            }
        }
    }
}
