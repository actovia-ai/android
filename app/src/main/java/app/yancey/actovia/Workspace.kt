package app.yancey.actovia

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64

internal const val GROUPS = "philharmonic/conversations"

internal class Workspace(
    val app: Application,
    val computer: Computer,
    private val revoked: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val api = Transport(computer)
    private var listing: Job? = null
    private val rooms = mutableStateMapOf<String, Room>()
    private var scheduledChatRefresh: Job? = null
    var scheduledChatIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var room by mutableStateOf<Room?>(null)
        private set
    var index by mutableStateOf(Index(emptyList()))
        private set
    var query by mutableStateOf("")
        private set
    var groups by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var note by mutableStateOf<String?>(null)
    var settings by mutableStateOf<SettingsState?>(null)
        private set
    var tone by mutableStateOf(Tone.neutral)
    // A save can outlive the settings screen. Reopening must not race the previous write.
    val settingsWrite = Mutex()
    var backingUp by mutableStateOf(false)
    var background = false
    val alerts = ReplyAlerts(app, computer.pin)
    val push = PhonePush(this)

    fun openSettings() {
        settings = SettingsState(this).also { it.reload() }
    }

    fun closeSettings() {
        settings?.dispose()
        settings = null
    }

    var deviceName by mutableStateOf("")
        private set

    init {
        newChat()
        refresh()
        refreshScheduledChatIds()
        launch {
            // Offline appearance is cosmetic and must never block opening a conversation.
            try {
                val row = api.json("settings") as JSONObject
                if (settings == null) tone = Tone.from(row.string("colorTone"))
            } catch (e: Exception) {
                if (e is CancellationException || (e is HttpFailure && e.status == 401)) throw e
            }
        }
    }

    fun close() {
        closeSettings()
        scope.cancel()
        api.close()
        rooms.clear()
    }

    fun launch(action: suspend () -> Unit): Job = scope.launch {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is HttpFailure && e.status == 401) revoked() else note = app.problem(e)
        }
    }

    fun search(text: String, group: Boolean = groups) {
        query = text
        groups = group
        index = Index(emptyList())
        refresh(debounce = text.isNotBlank())
    }

    fun refresh(older: Boolean = false, debounce: Boolean = false) {
        listing?.cancel()
        listing = launch {
            loading = true
            try {
                if (debounce) delay(280)
                val term = query.trim()
                val isGroup = groups
                val cursor = if (older) index.cursor else null
                val result = withContext(Dispatchers.Default) {
                    val data = when {
                        isGroup -> api.json(GROUPS)
                        term.isNotEmpty() -> api.json("chat/search", query = mapOf("query" to term))
                        else -> api.json("history", query = mapOf("limit" to "40", "before" to cursor))
                    }
                    Index.parse(data, isGroup)
                }
                index = when {
                    older -> Index((index.threads + result.threads).distinctBy { it.id }, result.cursor)
                    isGroup -> Index(result.threads.filter { it.title.contains(term, ignoreCase = true) })
                    else -> result
                }
            } finally {
                loading = false
            }
        }
    }

    fun refreshScheduledChatIds() {
        scheduledChatRefresh?.cancel()
        scheduledChatRefresh = launch {
            val upcoming = api.json("philharmonic/tasks/upcoming") as JSONArray
            val recurring = api.json("philharmonic/tasks/recurring") as JSONArray
            scheduledChatIds = scheduledChatIds(upcoming, recurring)
        }
    }

    fun sidebarRows(): List<ThreadRef> {
        if (groups || query.isNotBlank()) return index.threads
        val active = rooms.values.filter {
            !it.ref.group && (it.busy || it.draft.isNotBlank() || it.image != null)
        }.map { active ->
            active.ref.copy(
                title = active.ref.title.ifBlank {
                    active.draft.ifBlank { app.getString(R.string.new_chat) }.take(80)
                },
                snippet = if (active.busy) app.getString(R.string.working) else app.getString(R.string.draft)
            )
        }
        return (active + index.threads).distinctBy { it.id }
    }

    fun newChat() {
        if (room?.let { it.fresh && it.draft.isBlank() && it.image == null && !it.decoding } == true) return
        val ref = ThreadRef()
        rooms[ref.id] = Room(this, ref, fresh = true)
        select(ref)
    }

    fun select(thread: ThreadRef) {
        val previous = room
        if (previous?.ref?.id == thread.id) return
        previous?.leave()
        room = thread.let { ref ->
            rooms.getOrPut(ref.id) { Room(this, ref) }.also { it.open() }
        }
        prune()
    }

    fun prune() {
        // Hold onto active replies and unsent drafts. Other transcripts are paged back on demand.
        rooms.filterValues { value ->
            value !== room && !value.busy && !value.decoding && value.draft.isBlank() && value.image == null
        }.keys.forEach { rooms.remove(it) }
    }

    fun createGroup(title: String) = launch {
        val result = api.json(GROUPS, "POST", JSONObject().put("title", title.trim())) as JSONObject
        select(ThreadRef(result.getString("id"), title.trim(), group = true))
        refresh()
    }

    fun edit(ref: ThreadRef, name: String? = null, favorite: Boolean? = null) = launch {
        val body = JSONObject().put("id", ref.id).put("title", name).put("favorite", favorite)
        api.json(if (ref.group) "$GROUPS/${ref.id}" else "chat", "PUT", body)
        rooms[ref.id]?.let { it.ref = ref.copy(title = name ?: ref.title, favorite = favorite ?: ref.favorite) }
        refresh()
    }

    fun delete(ref: ThreadRef) = launch {
        if (rooms[ref.id]?.busy == true) {
            note = app.getString(R.string.stop_first)
            return@launch
        }
        if (rooms[ref.id]?.fresh != true) {
            api.json(if (ref.group) "$GROUPS/${ref.id}" else "chat/${ref.id}", "DELETE")
        }
        if (room?.ref?.id == ref.id) newChat()
        rooms.remove(ref.id)
        refresh()
    }

    suspend fun loadDevice() {
        deviceName = (api.json("pair") as JSONObject).getString("name")
    }

    fun renameDevice(value: String) = launch {
        api.json("pair", "PATCH", JSONObject().put("name", value.trim()))
        deviceName = value.trim()
    }

    suspend fun jpeg(uri: Uri): String = withContext(Dispatchers.IO) {
        val source = ImageDecoder.createSource(app.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val longest = maxOf(info.size.height, info.size.width)
            if (longest > 1600) decoder.setTargetSize(
                (info.size.width * 1600L / longest).toInt().coerceAtLeast(1),
                (info.size.height * 1600L / longest).toInt().coerceAtLeast(1)
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        try {
            val bytes = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes))
            Base64.getEncoder().encodeToString(bytes.toByteArray())
        } finally {
            bitmap.recycle()
        }
    }
}
