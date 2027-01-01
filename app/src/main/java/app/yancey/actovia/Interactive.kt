package app.yancey.actovia

import org.json.JSONObject

internal data class Question(val id: String, val text: String, val options: List<String>, val multi: Boolean, val other: Boolean)
internal data class Interactive(
    val kind: String, val title: String, val questions: List<Question> = emptyList(),
    val note: String? = null, val submit: String? = null, val reject: String? = null,
    val details: String? = null, val steps: List<String> = emptyList(),
) {
    fun answer(run: String, decision: Boolean?, lines: List<String>): String {
        val head = JSONObject().put("block", kind).put("ref", run).put("title", title)
        if (decision != null) head.put("decision", if (decision) "approve" else "reject")
        return "```actovia-answer\n$head\n```\n\n" + lines.joinToString("\n")
    }
}

private fun String.line(max: Int): String = also {
    require(it.length in 1..max && '\n' !in it && '\r' !in it)
}

private fun JSONObject.label(name: String, max: Int): String? {
    if (isNull(name)) return null
    return (get(name) as String).also { require(it.length <= max) }.ifBlank { null }
}

internal fun parseInteractive(kind: String, source: String): Interactive? {
    if (source.length > 48000 || kind !in setOf("ask", "confirm", "steps", "stock")) return null
    return runCatching {
        val fields = JSONObject(source)
        val title = fields.label("title", 200)?.line(200).orEmpty()
        val note = fields.label("note", if (kind == "stock") 300 else 120)
        if (kind in setOf("ask", "confirm")) require(title.isNotBlank())
        when (kind) {
            "ask" -> {
                val items = fields.getJSONArray("questions")
                require(items.length() in 1..8)
                val questions = items.objects().map { item ->
                    val type = item.get("type") as String
                    val options = item.getJSONArray("options")
                    val id = item.get("id") as String
                    require(options.length() in 2..8 && type in setOf("single", "multi") && id.matches(Regex("[a-z0-9_-]{1,32}")))
                    require(item.isNull("other") || item.opt("other") is Boolean)
                    val values = List(options.length()) { (options.get(it) as String).line(80) }
                    require(values.distinct().size == values.size)
                    Question(id, (item.get("text") as String).line(200), values, type == "multi", item.optBoolean("other"))
                }
                require(questions.distinctBy { it.id }.size == items.length() &&
                    questions.distinctBy { it.text }.size == items.length())
                Interactive(kind, title, questions, note, fields.label("submit", 40))
            }
            "confirm" -> Interactive(kind, title, note = note, submit = fields.label("approve", 40),
                reject = fields.label("reject", 40), details = fields.label("details", 1000))
            "steps" -> {
                val items = fields.getJSONArray("steps")
                require(items.length() in 2..12)
                Interactive(kind, title, steps = List(items.length()) { (items.getJSONObject(it).get("text") as String).line(300) })
            }
            else -> {
                val symbol = fields.get("symbol") as String
                require(symbol.length <= 40 && symbol.matches(Regex("[A-Z0-9_.]+:[A-Z0-9_.-]+")))
                require(fields.isNull("range") || fields.string("range") in setOf("1D", "1M", "3M", "12M", "60M", "ALL"))
                Interactive(kind, symbol, note = note)
            }
        }
    }.getOrNull()
}

internal fun readableAnswer(text: String): String? {
    if (!text.startsWith("```actovia-answer\n")) return null
    val end = text.indexOf("\n```\n\n")
    if (end !in 18..4096 || end != text.indexOf('\n', text.indexOf('\n') + 1)) return null
    val head = runCatching { JSONObject(text.substringAfter('\n').substringBefore('\n')) }.getOrNull() ?: return null
    if (head.string("ref") == null || head.string("block") !in setOf("ask", "confirm")) return null
    return text.substring(end + 6).takeIf { it.isNotBlank() }
}
