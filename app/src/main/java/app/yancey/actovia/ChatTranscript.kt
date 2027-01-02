package app.yancey.actovia

// Text beside these calls describes the work, as in the desktop and iPhone timelines.
// Keep authored text beside other tools (including third-party tools) in the answer.
internal val narratingTools = setOf(
    "web_search", "web_fetch", "read_file", "write_file", "edit_file", "list_directory", "find_files", "grep",
    "lcm_grep", "lcm_describe", "lcm_expand", "search_knowledge_base", "search_chat_history", "recall"
)

private val inlineTools = setOf(
    "weather", "create_artifact", "image_generation", "computer_use", "deep_research", "map_itinerary", "update_memory"
)

internal data class ToolStep(val line: Line, val call: ToolCall? = line.result?.call) {
    val name get() = line.tool ?: call?.name
    val isNote get() = name == null && line.result == null
    val pending get() = call != null && line.result == null
}

internal data class ChatTurnModel(
    val id: String,
    val run: String,
    val body: List<Line>,
    val steps: List<ToolStep> = emptyList(),
    val sources: List<SourceLink> = emptyList(),
    val timestamp: Long? = null,
    val durationMs: Long? = null,
    val references: Map<Int, Int> = emptyMap(),
) {
    val role get() = body.firstOrNull()?.role ?: "assistant"
    val failed = steps.count { it.line.result?.failed == true }
    val pending = steps.lastOrNull { it.pending }
    val truncated = body.any { it.truncated }
    val hasAnswer = body.any { it.role == "assistant" && it.text.isNotBlank() }
}

// Group after resolving calls and hiding discarded attempts. A single lazy item owns the
// answer, so adding a fetch or replacing a pending call cannot push the user's scroll position.
internal fun List<Line>.transcript(olderSources: List<SourceLink> = emptyList()): List<ChatTurnModel> {
    val lines = visible()
    val ranked = mutableMapOf<Int, SourceLink>()
    olderSources.forEach { source -> source.rank?.let { ranked[it] = source } }
    val turns = ArrayList<ChatTurnModel>()
    var index = 0
    val occurrences = mutableMapOf<String, Int>()
    while (index < lines.size) {
        val first = lines[index]
        if (first.role != "assistant" && first.role != "toolResult") {
            turns += ChatTurnModel(first.id, first.run, listOf(first), timestamp = first.timestamp)
            index++
            continue
        }
        val body = mutableListOf<Line>()
        val steps = mutableListOf<ToolStep>()
        val sources = linkedMapOf<String, SourceLink>()
        var timestamp: Long? = null
        var duration: Long? = null
        while (index < lines.size) {
            val line = lines[index]
            if (line.run != first.run || (line.role != "assistant" && line.role != "toolResult")) break
            index++
            if (line.role == "toolResult") {
                line.result?.links?.forEach { source ->
                    source.rank?.let { ranked[it] = source }
                    sources.putIfAbsent(source.link, source)
                }
                if (line.picture != null || line.result?.artifact != null || line.tool in inlineTools) body += line
                else steps += ToolStep(line)
                continue
            }
            timestamp = line.timestamp ?: timestamp
            duration = line.durationMs ?: duration
            if (line.narrates && line.text.isNotBlank() && !line.truncated) {
                steps += ToolStep(line, null)
            } else if (line.text.isNotBlank() || line.truncated || line.imageCount > 0) {
                body += if (line.calls.isEmpty()) line else line.copy(calls = emptyList())
            }
            for (call in line.calls) steps += ToolStep(line, call)
        }
        val occurrence = occurrences.getOrDefault(first.run, 0)
        occurrences[first.run] = occurrence + 1
        val cited = linkedMapOf<String, SourceLink>()
        val numbers = mutableMapOf<String, Int>()
        val references = mutableMapOf<Int, Int>()
        for (line in body) for (rank in line.citationRanks) {
            val source = ranked[rank] ?: continue
            cited.putIfAbsent(source.link, source)
            references[rank] = numbers.getOrPut(source.link) { cited.size }
        }
        for (source in sources.values) cited.putIfAbsent(source.link, source)
        turns += ChatTurnModel("turn:${first.run}:$occurrence", first.run, body, steps,
            cited.values.toList(), timestamp, duration, references)
    }
    return turns
}
