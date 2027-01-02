package app.yancey.actovia

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.util.Base64
import java.util.UUID

internal fun JSONObject.string(key: String): String? =
    (opt(key) as? String)?.takeIf { it.isNotBlank() }

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

internal class Computer(
    val hosts: List<String>,
    val port: Int,
    val pin: String,
    val name: String,
    val token: String? = null,
    val deviceId: String? = null,
) {
    fun paired(reply: JSONObject, host: String) = Computer(
        listOf(host) + (hosts - host), port, pin, name,
        requireNotNull(reply.string("token")), requireNotNull(reply.string("deviceId"))
    )

    fun encode(): JSONObject = JSONObject().put("hosts", JSONArray(hosts)).put("port", port)
        .put("pin", pin).put("name", name).put("token", token).put("deviceId", deviceId)

    companion object {
        fun decode(item: JSONObject): Computer {
            val hosts = item.getJSONArray("hosts")
            return Computer(
                List(hosts.length()) { hosts.getString(it) }, item.getInt("port"),
                item.getString("pin"), item.getString("name"),
                item.getString("token"), item.getString("deviceId")
            )
        }
    }
}

// Never let a URI supply an authority, path or header to an authenticated request.
internal class Pairing(val computer: Computer, val code: String) {
    companion object {
        fun parse(input: String): Pairing? = runCatching {
            require(input.length <= 8192)
            val uri = URI(input.trim())
            require(uri.scheme == "actovia" && uri.rawAuthority == "pair" &&
                uri.rawPath.isEmpty() && uri.fragment == null)
            val fields = mutableMapOf<String, String>()
            for (entry in uri.rawQuery.split('&')) {
                val key = entry.substringBefore('=')
                require(key !in fields)
                fields[key] = URLDecoder.decode(entry.substringAfter('=', ""), "UTF-8")
            }
            val hosts = fields.getValue("h").split(',').map(String::trim).distinct()
            require(hosts.size in 1..32 && hosts.all {
                it.length in 1..253 && it.matches(Regex("[a-zA-Z0-9_-]+(\\.[a-zA-Z0-9_-]+)*"))
            })
            val port = fields.getValue("p").toInt()
            require(port in 1..65535)
            val pin = fields.getValue("f")
            require(pin.length == 43 && Base64.getUrlDecoder().decode(pin).size == 32)
            val code = fields.getValue("c")
            require(code.matches(Regex("[a-zA-Z0-9_-]{1,64}")))
            val name = fields["n"]?.trim()?.takeIf(String::isNotBlank) ?: hosts.first()
            Pairing(Computer(hosts, port, pin, name.take(128)), code)
        }.getOrNull()
    }
}

internal data class ThreadRef(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val favorite: Boolean = false,
    val snippet: String? = null,
    val group: Boolean = false,
)

internal data class Index(val threads: List<ThreadRef>, val cursor: String? = null) {
    companion object {
        fun parse(json: Any, groups: Boolean = false): Index {
            val page = json as? JSONObject
            val rows = if (page == null) (json as JSONArray).objects()
            else page.optJSONArray("favorites").objects() + page.getJSONArray("chats").objects()
            return Index(rows.filterNot { it.optBoolean("archived") }.map { row ->
                ThreadRef(
                    row.string("chatId") ?: row.getString("id"), row.string("title").orEmpty(),
                    row.optBoolean("favorite"),
                    row.optJSONArray("snippets")?.optJSONObject(0)?.string("text")
                        ?: row.optJSONObject("latestMessage")?.string("content"),
                    groups
                )
            }.distinctBy { it.id }, page?.string("olderCursor"))
        }
    }
}

internal data class Line(
    val id: String,
    val role: String,
    val text: String,
    val run: String = id,
    val attempt: String? = null,
    val tool: String? = null,
    val truncated: Boolean = false,
    val question: String? = null,
    val options: List<String> = emptyList(),
    val pictures: List<String?> = emptyList(),
    val calls: List<ToolCall> = emptyList(),
    val result: ToolResult? = null,
    val timestamp: Long? = null,
    val durationMs: Long? = null,
    val narrates: Boolean = calls.isNotEmpty() && calls.all { it.name in narratingTools },
) {
    val imageCount get() = pictures.size
    val picture get() = pictures.firstOrNull()
    // The desktop also flags a short caption as truncated when only the
    // base64 image was cut. Fetch the images inline without an extra button.
    val needsExpansion get() = truncated && (role != "user" || pictures.isEmpty() || '…' in text)

    val citationRanks by lazy(LazyThreadSafetyMode.NONE) {
        if (role == "assistant" && '【' in text) citationMarkers.findAll(text)
            .flatMap { it.ranks() }.distinct().toList() else emptyList()
    }

    companion object {
        fun parse(row: JSONObject, fallbackRun: String? = null): Line {
            val id = row.getString("id")
            val blocks = row.optJSONArray("content").objects()
            val text = row.string("content") ?: blocks.mapNotNull {
                when (it.string("type")) {
                    "text" -> it.optJSONObject("file")?.string("name") ?: it.string("text")
                    else -> null
                }
            }.joinToString("\n").ifBlank { row.string("errorMessage").orEmpty() }
            val pending = row.optJSONArray("parts").objects().firstOrNull {
                it.string("kind") == "question" && it.string("status") == "pending"
            }
            val options = pending?.optJSONArray("options")
            val withData = !row.optBoolean("truncated") && row.string("role") in setOf("user", "toolResult")
            return Line(
                id, row.getString("role"), text, row.string("runId") ?: fallbackRun ?: id,
                row.string("attempt"), row.string("toolName"), row.optBoolean("truncated"),
                pending?.string("questionId"),
                if (options == null) emptyList() else List(options.length()) { options.getString(it) },
                blocks.filter { it.string("type") == "image" }.map { if (withData) it.string("data") else null },
                if (row.string("role") == "assistant") blocks.mapNotNull(ToolCall::parse) else emptyList(),
                if (row.string("role") == "toolResult") ToolResult.parse(row, text) else null,
                (row.string("createdAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
                    ?: row.optLong("timestamp")).takeIf { it > 0 },
                row.optLong("durationMs").takeIf { it > 0 }
            )
        }
    }
}

internal fun List<Line>.visible(): List<Line> {
    val hidden = filter { it.attempt == "folded" || it.attempt == "hidden" }.mapTo(hashSetOf()) { it.run }
    // Older history pages omit runId on the messages following a user question.
    var current: String? = null
    return mapNotNull { line ->
        val run = when {
            line.role == "user" || line.run != line.id -> line.run
            line.role == "assistant" || line.role == "toolResult" -> current ?: line.run
            else -> line.run
        }
        current = run
        if (run in hidden) null else if (line.run == run) line else line.copy(run = run)
    }.mergeTools()
}

internal fun List<Line>.upsert(line: Line): List<Line> {
    val index = indexOfLast { it.id == line.id }
    return if (index == -1) this + line else toMutableList().apply { set(index, line) }
}

// The desktop returns the stored run, replacing optimistic and partial rows in place.
internal fun List<Line>.finish(event: JSONObject, run: String): List<Line> {
    val stored = event.getJSONArray("messages").objects().map { Line.parse(it, run) }
    val attempts = event.optJSONObject("attempts") ?: return stored
    val at = indexOfFirst { it.run == run }
    val merged = filterNot { it.run == run }.toMutableList()
    merged.addAll(if (at < 0) merged.size else at, stored)
    return merged.map { if (it.role == "user") it.copy(attempt = attempts.string(it.id)) else it }
}

internal data class Options(val effort: String? = null, val research: Boolean = false)

internal fun turn(
    chat: String, line: Line, options: Options,
    image: String? = null, original: JSONObject? = null,
): JSONObject {
    val content: Any = if (image == null) line.text else JSONArray()
        .put(JSONObject().put("type", "text").put("text", line.text))
        .put(JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", image))
    val message = JSONObject().put("id", line.id).put("runId", line.id)
        .put("role", "user").put("timestamp", System.currentTimeMillis()).put("content", content)
    if (original != null) {
        require(original.getString("role") == "user" && !original.optBoolean("truncated"))
        message.put("content", original.get("content"))
            .put("alternateOf", original.string("alternateOf") ?: original.getString("id"))
    }
    val tools = JSONArray()
    if (options.research) tools.put("Deep Research")
    return JSONObject().put("id", chat).put("protocol", 2).put("message", message)
        .put("advancedTools", tools).put("reasoningEffort", options.effort)
        // Request the base markup vocabulary. Media, layers and datasets require extra renderers.
        .apply { if (!options.research) put("followUps", true).put("interactiveUI", 2) }
}

internal data class Approval(
    val run: String, val call: String, val tool: String, val summary: String,
    val expires: Long, val truncated: Boolean,
) {
    constructor(event: JSONObject) : this(
        event.getString("runId"), event.getString("toolCallId"), event.getString("toolName"),
        event.getString("summary"), event.getLong("expiresAt"), event.optBoolean("truncated")
    )

    fun decision(allow: Boolean): JSONObject = JSONObject().put("runId", run).put("toolCallId", call)
        .put("decision", if (allow) "allow" else "deny")
}

internal fun readEvents(reader: BufferedReader, consume: (JSONObject) -> Unit) {
    val data = StringBuilder()
    while (true) {
        val line = reader.readLine() ?: break
        when {
            line.isEmpty() && data.isNotEmpty() -> {
                consume(JSONObject(data.toString()))
                data.clear()
            }
            line.startsWith("data:") -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.substring(5).removePrefix(" "))
            }
        }
    }
}

internal fun sanitize(summary: String): String = summary
    .replace(Regex("\\p{Cf}"), "")
    .replace(Regex("\\r\\n|[\\r\\n\\u2028\\u2029\\u0085]"), "⏎")
    .replace('\t', '⇥')
    .replace(Regex("\\p{Cc}"), "�")
