package app.yancey.actovia

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal class UnreadableSettings : Exception()
internal class ChangedDestination : Exception()

// Some Chinese keyboards emit wide punctuation even in a URI field. Make the conversion
// visible while typing so validation, key protection and the eventual request all agree.
internal fun normalizeProviderAddress(input: String) = input.replace('：', ':').replace('／', '/')
    .replace('。', '.').replace('．', '.')

internal fun JSONObject.column(key: String): JSONObject = when {
    isNull(key) -> JSONObject()
    else -> optJSONObject(key) ?: throw UnreadableSettings()
}

// The desktop replaces JSON columns wholesale. Only mutate a newly fetched copy and echo the
// current backup timestamp, including null. Never send the entire settings response back.
internal class SettingsPatch(private val fresh: JSONObject) {
    val body = JSONObject()
        .put("id", fresh.string("id") ?: throw UnreadableSettings())
        .put("lastBackupAt", when (val date = fresh.opt("lastBackupAt")) {
            null, JSONObject.NULL -> JSONObject.NULL
            is String -> date
            else -> throw UnreadableSettings()
        })

    fun text(name: String, value: String) {
        if (!fresh.isNull(name) && fresh.opt(name) !is String) throw UnreadableSettings()
        body.put(name, value)
    }

    fun update(name: String, change: (JSONObject) -> Unit) {
        val column = JSONObject(fresh.column(name).toString())
        change(column)
        body.put(name, column)
    }

    fun tool(name: String, enabled: Boolean) = update("tools") { tools ->
        val disabled = disabledTools(tools).filterNot { it == name }.toMutableList()
        if (!enabled) disabled.add(name)
        tools.put("disabledTools", JSONArray(disabled))
    }

    fun personality(changes: Map<String, String>) {
        changes["interactiveUIIntensity"]?.let { text("interactiveUIIntensity", it) }
        val fields = changes - "interactiveUIIntensity"
        if (fields.isNotEmpty()) update("personality") { column ->
            fields.forEach { (key, value) ->
                if (value.isBlank()) column.remove(key) else column.put(key, value.trim())
            }
        }
    }

    fun provider(provider: Provider, model: String, changeSelection: Boolean, changes: Map<String, String>,
                 baseline: JSONObject, cached: JSONArray?) {
        if (changeSelection) update("providerConfig") { config ->
            val old = config.string("provider") == provider.name && config.string("model") == model
            config.put("provider", provider.name)
            if (model.isBlank()) config.remove("model") else config.put("model", model)
            val snapshot = cached.objects().firstOrNull { it.string("id") == model }?.optJSONObject("snapshot")
            if (snapshot != null) config.put("modelSnapshot", snapshot)
            else if (!old) config.remove("modelSnapshot")
        }
        if (changes.isNotEmpty()) update("providers") { providers ->
            for (p in providersList) {
                val key = p.key ?: continue
                val destination = p.address ?: continue
                val before = p.destination(providers.string(destination))
                val after = p.destination(changes[destination] ?: baseline.string(destination))
                if (key in changes && !changes[key].isNullOrBlank() && destination !in changes && before != after) {
                    throw ChangedDestination()
                }
                if (destination in changes && before != after && providers.string(key) != null && key !in changes) {
                    throw ChangedDestination()
                }
            }
            changes.forEach { (key, value) ->
                if (key.endsWith("ApiKey") && value.trim().startsWith("••••")) throw ChangedDestination()
                providers.put(key, if (value.isBlank()) JSONObject.NULL else value.trim())
            }
        }
    }
}

internal fun disabledTools(tools: JSONObject): List<String> {
    if (tools.isNull("disabledTools")) return emptyList()
    val names = tools.optJSONArray("disabledTools") ?: throw UnreadableSettings()
    return List(names.length()) { names.opt(it) as? String ?: throw UnreadableSettings() }
}

internal data class Provider(val name: String, val key: String?, val address: String?, val fallback: String? = null) {
    val canList get() = name != "Azure OpenAI" && name != "Amazon Bedrock"
    fun destination(value: String?): String? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: fallback ?: return null
        val url = raw.toHttpUrlOrNull() ?: return raw
        return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/').ifEmpty { "/" }).build().toString()
    }
}

internal val providersList = listOf(
    Provider("OpenAI GPT", "openaiApiKey", "openaiBaseUrl", "https://api.openai.com/v1"),
    Provider("Azure OpenAI", "azureOpenaiApiKey", "azureOpenAiEndpoint"),
    Provider("Amazon Bedrock", "bedrockApiKey", null),
    Provider("Anthropic Claude", "anthropicApiKey", "anthropicBaseUrl", "https://api.anthropic.com"),
    Provider("Google Gemini", "googleGeminiApiKey", "googleGeminiBaseUrl", "https://generativelanguage.googleapis.com/v1beta"),
    Provider("xAI Grok", "xAiApiKey", "xAiBaseUrl", "https://api.x.ai/v1"),
    Provider("Ollama", null, "ollamaBaseUrl")
)

internal data class MemoryDraft(
    val section: String, val title: String, val summary: String, val details: List<String>
) {
    constructor(entry: JSONObject) : this(
        entry.string("section") ?: "profile", entry.string("key").orEmpty(), entry.string("summary").orEmpty(),
        entry.optJSONArray("details")?.let { list -> List(list.length()) { list.getString(it) } }.orEmpty()
    )

    fun body(original: MemoryDraft?): JSONObject = JSONObject().apply {
        require(title.isNotBlank())
        if (original == null) put("section", section).put("source", "explicit")
        if (original?.title != title) put("key", title.trim())
        if (original?.summary != summary) put("summary", summary.trim())
        if (original?.details != details) put("details", JSONArray(details.map { it.trim() }.filter { it.isNotEmpty() }))
    }
}

internal data class UsageStats(
    val today: LocalDate,
    val daily: List<Long>, val peak: Long, val streak: Int, val longest: Int, val top: List<JSONObject>
) {
    companion object {
        fun from(usage: JSONObject, today: LocalDate = LocalDate.now()): UsageStats {
            val days = mutableMapOf<LocalDate, Long>()
            for (row in usage.optJSONArray("daily").objects()) {
                val date = runCatching { LocalDate.parse(row.getString("date")) }.getOrNull() ?: continue
                days[date] = (days[date] ?: 0L) + row.optLong("tokens")
            }
            var longest = 0
            var run = 0
            var last: LocalDate? = null
            for (day in days.filterValues { it > 0 }.keys.sorted()) {
                run = if (last?.plusDays(1) == day) run + 1 else 1
                longest = maxOf(longest, run)
                last = day
            }
            val daily = List(30) { days[today.minusDays(29L - it)] ?: 0L }
            val models = usage.optJSONArray("models").objects().sortedByDescending { it.tokens() }.take(5)
            return UsageStats(today, daily, days.values.maxOrNull()?.coerceAtLeast(0L) ?: 0,
                if (last == today || last == today.minusDays(1)) run else 0, longest, models)
        }
    }
}

internal fun JSONObject.tokens() = optLong("inputTokens") + optLong("outputTokens")
