package app.yancey.actovia

import org.json.JSONArray
import org.json.JSONTokener

internal data class FollowUp(val text: String, val schedule: Boolean)
internal enum class AlignmentHint { Start, Center, End }
internal sealed interface ReplyPart {
    data class Prose(val text: String) : ReplyPart
    data class Code(val language: String, val text: String, val closed: Boolean) : ReplyPart
    data class Table(val rows: List<List<String>>, val align: List<AlignmentHint>) : ReplyPart
}
internal data class RichReply(val body: String, val parts: List<ReplyPart>, val suggestions: List<FollowUp>)

private fun suggestions(json: String): List<FollowUp> {
    if (json.length > 1600) return emptyList()
    return runCatching {
        val reader = JSONTokener(json)
        val items = reader.nextValue() as JSONArray
        require(reader.nextClean() == '\u0000' && items.length() in 1..3)
        List(items.length()) { i ->
            val item = items.getJSONObject(i)
            val text = item.opt("text") as String
            require(item.length() == 2 && text.length in 1..220 && text.isNotBlank() && '\n' !in text && '\r' !in text)
            val kind = item.string("type")
            require(kind == "prompt" || kind == "schedule")
            FollowUp(text.trim(), kind == "schedule")
        }.also { require(it.distinctBy(FollowUp::text).size == it.size) }
    }.getOrDefault(emptyList())
}

private val fence = Regex("""^ {0,3}(`{3,}|~{3,})(.*)$""")
private val separator = Regex(""":?-+:?""")

// Split only unescaped pipes, preserving Markdown escapes for the inline renderer.
private fun cells(line: String): List<String>? {
    if ('|' !in line || line.startsWith("    ")) return null
    val row = line.trim()
    val parts = mutableListOf<String>()
    val cell = StringBuilder()
    var index = 0
    var divided = false
    while (index < row.length) {
        val c = row[index++]
        when {
            c == '\\' && index < row.length -> {
                if (row[index] != '|') cell.append(c)
                cell.append(row[index++])
            }
            c == '|' -> {
                divided = true
                if (index > 1) parts += cell.toString().trim()
                cell.clear()
            }
            else -> cell.append(c)
        }
    }
    if (cell.isNotEmpty()) parts += cell.toString().trim()
    return parts.takeIf { divided && it.isNotEmpty() }
}

// Keep ordinary Markdown intact. A fenced example can itself contain tables or Actovia fences.
internal fun parseReply(source: String): RichReply {
    val lines = source.lines()
    val parts = mutableListOf<ReplyPart>()
    var prose = 0
    var i = 0
    fun flush() {
        if (i > prose) {
            val text = lines.subList(prose, i).joinToString("\n").trim('\n')
            if (text.isNotBlank()) parts += ReplyPart.Prose(text)
        }
    }
    while (i < lines.size) {
        val line = lines[i]
        val start = fence.matchEntire(line)
        if (start != null) {
            val (mark, info) = start.destructured
            if (mark[0] == '`' && '`' in info) { i++; continue }
            var end = i + 1
            while (end < lines.size) {
                val close = lines[end].trimEnd(' ', '\t')
                if (!close.startsWith("    ") && close.trimStart(' ').let { it.length >= mark.length && it.all { c -> c == mark[0] } }) break
                end++
            }
            val closed = end < lines.size
            val content = lines.subList(i + 1, end).joinToString("\n")
            flush()
            if (line.trimEnd(' ', '\t') == "```actovia-follow-ups" &&
                (!closed || lines.subList(end + 1, lines.size).all { it.isBlank() })) {
                val body = lines.subList(0, i).joinToString("\n").trimEnd()
                return RichReply(body, parts, if (closed) suggestions(content) else emptyList())
            }
            parts += ReplyPart.Code(info.trim(), content, closed)
            i = if (closed) end + 1 else end
            prose = i
            continue
        }
        val next = lines.getOrNull(i + 1)
        if ('|' in line && next != null && '-' in next && '|' in next) {
            val head = cells(line)
            val hints = cells(next)
            if (head != null && hints != null && head.size <= 32 && head.size == hints.size &&
                hints.all { separator.matches(it) }) {
                val rows = mutableListOf(head)
                var end = i + 2
                while (end < lines.size && !fence.matches(lines[end])) {
                    val row = cells(lines[end]) ?: break
                    if (row.size > head.size) break
                    rows += List(head.size) { row.getOrNull(it).orEmpty() }
                    end++
                }
                flush()
                parts += ReplyPart.Table(rows, hints.map {
                    when {
                        !it.endsWith(':') -> AlignmentHint.Start
                        it.startsWith(':') -> AlignmentHint.Center
                        else -> AlignmentHint.End
                    }
                })
                i = end
                prose = i
                continue
            }
        }
        i++
    }
    flush()
    return RichReply(source, parts, emptyList())
}
