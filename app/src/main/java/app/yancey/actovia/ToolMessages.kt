package app.yancey.actovia

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

private fun JSONObject.summary(): String? =
    listOf("command", "query", "url", "path", "filePath", "location", "title", "subject", "prompt")
        .firstNotNullOfOrNull { string(it) }?.take(400)

internal data class ToolCall(val id: String, val name: String, val summary: String?, val input: String?) {
    companion object {
        fun parse(block: JSONObject): ToolCall? {
            if (block.string("type") != "toolCall") return null
            val args = block.optJSONObject("arguments")
            return ToolCall(block.string("id").orEmpty(), block.string("name") ?: return null,
                args?.summary(), args?.takeIf { it.length() > 0 }?.toString(2))
        }
    }
}

internal data class Artifact(val id: String, val chat: String?, val title: String?, val code: String?)
internal data class SourceLink(val title: String, val host: String, val link: String)

private fun sourceLink(value: JSONObject): SourceLink? {
    val link = value.string("link") ?: value.string("url") ?: return null
    val uri = runCatching { URI(link) }.getOrNull() ?: return null
    if (uri.scheme !in setOf("http", "https") || uri.userInfo != null || uri.host == null) return null
    return SourceLink(value.string("title") ?: uri.host, uri.host, link)
}

internal data class ToolResult(
    val id: String, val failed: Boolean, val summary: String?, val output: String,
    val links: List<SourceLink>, val artifact: Artifact?, val call: ToolCall? = null
) {
    companion object {
        fun parse(row: JSONObject, text: String): ToolResult {
            val name = row.string("toolName")
            val details = row.optJSONObject("details")
            val payload = details?.optJSONArray("content").objects().firstOrNull()?.string("text") ?: text
            val fields = if (details == null || (details.optJSONArray("content") != null && !details.has("type"))) {
                if (payload.trimStart().startsWith('{')) runCatching { JSONObject(payload) }.getOrNull() else null
            } else details
            val terminal = name == "terminal" && fields?.has("exitCode") == true
            val failed = row.optBoolean("isError") || (terminal && fields?.optInt("exitCode", 0) != 0)
            val artifact = if (!failed && name == "create_artifact" && fields?.string("type") == "artifact") {
                fields.string("artifactId")?.let {
                    Artifact(it, fields.string("chatId"), fields.string("title"), fields.string("code"))
                }
            } else null
            val links = when (name) {
                "web_search" -> row.optJSONArray("details").objects().mapNotNull(::sourceLink)
                "web_fetch" -> listOfNotNull(fields?.let(::sourceLink))
                else -> emptyList()
            }.distinctBy { it.link }
            val current = fields?.optJSONObject("current")
            val weather = if (name == "weather" && current != null) listOfNotNull(
                fields.string("location"), current.string("condition"),
                current.string("tempC")?.let { "$it °C" }
            ).joinToString(" · ").ifEmpty { null } else null
            val terminalText = if (terminal) listOfNotNull(fields?.string("stdout"), fields?.string("stderr"))
                .joinToString("\n").trimEnd() else ""
            val output = when {
                artifact != null -> ""
                terminal -> listOfNotNull(fields?.string("command")?.let { "$ $it" }, terminalText.ifBlank { null },
                    "exit ${fields?.opt("exitCode")}").joinToString("\n")
                name == "read_file" && fields?.string("content") != null -> fields.getString("content")
                payload.isNotBlank() -> payload
                else -> fields?.toString(2).orEmpty()
            }
            return ToolResult(row.string("toolCallId").orEmpty(), failed, weather ?: fields?.summary(),
                output, links, artifact)
        }
    }
}

// A result replaces its matching call. A repeated id in a different turn must never inherit its arguments.
internal fun List<Line>.mergeTools(): List<Line> {
    val calls = mutableMapOf<String, Pair<Int, ToolCall>>()
    val rows = ArrayList<Line>(size)
    for (line in this) {
        if (line.role == "user") calls.clear()
        val result = line.result
        val match = result?.let { calls.remove(it.id) }
        if (match != null && (line.tool == null || line.tool == match.second.name)) {
            val (index, call) = match
            val owner = rows[index]
            if (owner.run == line.run || owner.id == owner.run || line.id == line.run) {
                rows[index] = owner.copy(calls = owner.calls - call)
                rows += line.copy(tool = call.name, result = result.copy(call = call))
                continue
            }
        }
        for (call in line.calls) if (call.id.isNotEmpty()) calls[call.id] = rows.size to call
        rows += line
    }
    return rows.filter { it.text.isNotBlank() || it.tool != null || it.calls.isNotEmpty() ||
        it.result != null || it.imageCount > 0 || it.truncated }
}
