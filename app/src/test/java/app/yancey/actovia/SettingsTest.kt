package app.yancey.actovia

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class SettingsTest {
    private val row = JSONObject("""{
        "id":"fresh","lastBackupAt":"2026-12-31T01:23:45Z",
        "colorTone":"rose","tools":{"disabledTools":["future","weather"],"desktopFlag":true},
        "providers":{"openaiApiKey":"•••• 0123","custom":"desktop"},
        "providerConfig":{"provider":"OpenAI GPT","model":"A","modelSnapshot":{"size":1},"effort":"high"}
    }""")
    private val openai = providersList.first()

    @Test fun hubAndTonesFollowIosOrder() {
        assertEquals(listOf(3, 1, 4, 2, 2), SettingsPage.entries.groupBy { it.group }.values.map { it.size })
        assertEquals(listOf("Theme", "Tone", "Notifications", "Connection", "Providers", "Tools", "Skills",
            "Mcp", "Personality", "Memory", "Profile", "Backup"), SettingsPage.entries.map { it.name })
        assertEquals(listOf("neutral", "emerald", "blue", "violet", "rose", "pink", "orange", "yellow"),
            Tone.entries.map { it.name })
        assertEquals(Tone.neutral, Tone.from("new-on-desktop"))
    }

    @Test fun singleToolChangePreservesUnknownToolsFieldsAndMostRecentBackup() {
        val patch = SettingsPatch(row).apply { tool("weather", true) }.body
        assertEquals(setOf("id", "lastBackupAt", "tools"), patch.keys().asSequence().toSet())
        assertEquals("fresh", patch.getString("id"))
        assertEquals(row.getString("lastBackupAt"), patch.getString("lastBackupAt"))
        assertEquals(listOf("future"), disabledTools(patch.column("tools")))
        assertTrue(patch.column("tools").getBoolean("desktopFlag"))
        assertEquals(2, disabledTools(row.column("tools")).size)
    }

    @Test fun nullableBackupAndUnreadableColumns() {
        row.remove("lastBackupAt")
        row.put("tools", JSONObject().put("disabledTools", JSONArray("[3]")))
        val patch = SettingsPatch(row).apply { text("colorTone", "orange") }.body
        assertEquals(JSONObject.NULL, patch.get("lastBackupAt"))
        assertFalse(patch.has("tools"))
        assertThrows(UnreadableSettings::class.java) { SettingsPatch(row).tool("weather", false) }
        row.put("memory", "legacy")
        assertThrows(UnreadableSettings::class.java) { SettingsPatch(row).update("memory") { it.put("lcmEnabled", false) } }
        assertThrows(UnreadableSettings::class.java) { SettingsPatch(JSONObject()) }
    }

    @Test fun mergesOnlyChangedPersonalityFieldsAndIntensity() {
        row.put("personality", JSONObject("""{"nickname":"old","warm":"more","customInstructions":"old"}"""))
        val patch = SettingsPatch(row).apply {
            personality(mapOf("nickname" to " New ", "customInstructions" to "", "interactiveUIIntensity" to "less"))
        }.body
        assertEquals("less", patch.getString("interactiveUIIntensity"))
        assertEquals("New", patch.column("personality").getString("nickname"))
        assertEquals("more", patch.column("personality").getString("warm"))
        assertFalse(patch.column("personality").has("customInstructions"))
    }

    @Test fun changedModelUsesMatchingSnapshotOrDropsOldOne() {
        val list = JSONArray("""[{"id":"B","snapshot":{"size":2}}]""")
        fun change(model: String) = SettingsPatch(row).apply {
            provider(openai, model, true, emptyMap(), JSONObject(), list)
        }.body
        assertEquals(2, change("B").column("providerConfig").column("modelSnapshot").getInt("size"))
        assertEquals(1, change("A").column("providerConfig").column("modelSnapshot").getInt("size"))
        assertFalse(change("C").column("providerConfig").has("modelSnapshot"))
        assertEquals("high", change("B").column("providerConfig").getString("effort"))
        assertFalse(change("B").has("providers"))
    }

    @Test fun movingEndpointRequiresExplicitClearOrReplacementAndKeepsOtherFields() {
        fun edit(fields: Map<String,String>) = SettingsPatch(row).apply {
            provider(openai, "", false, fields, row.column("providers"), null)
        }.body.column("providers")
        val address = mapOf("openaiBaseUrl" to "https://api.example.org/v1")
        assertThrows(ChangedDestination::class.java) { edit(address) }
        assertThrows(ChangedDestination::class.java) { edit(address + ("openaiApiKey" to "•••• 0123")) }
        assertTrue(edit(address + ("openaiApiKey" to "")).isNull("openaiApiKey"))
        assertEquals("desktop", edit(address + ("openaiApiKey" to "new")).getString("custom"))
        assertEquals("•••• 0123", edit(mapOf("openaiBaseUrl" to "https://api.openai.com/v1/")).getString("openaiApiKey"))
    }

    @Test fun chineseKeyboardAddressUsesVisibleAsciiSeparatorsBeforeCheckingDestination() {
        assertEquals("https://example.org:8080/v1", normalizeProviderAddress("https：／／example。org：8080／v1"))
        assertEquals(openai.destination(null), openai.destination(normalizeProviderAddress("https：／／api．openai。com／v1")))
    }

    @Test fun destinationChangedOnDesktopWhileEditingKey() {
        row.column("providers").put("openaiBaseUrl", "https://other.example.org")
        assertThrows(ChangedDestination::class.java) {
            SettingsPatch(row).provider(openai, "", false, mapOf("openaiApiKey" to "replacement"), JSONObject(), null)
        }
    }

    @Test fun memoryEditSendsOnlyChangedFields() {
        val original = MemoryDraft("topic", "Kotlin", "old", listOf("line 1\nline 2", "line 3"))
        assertEquals(0, original.body(original).length())
        val change = original.copy(summary = " next ").body(original)
        assertEquals(setOf("summary"), change.keys().asSequence().toSet())
        assertEquals("next", change.getString("summary"))
        val created = original.body(null)
        assertEquals("explicit", created.getString("source"))
        assertEquals("topic", created.getString("section"))
        assertEquals("line 1\nline 2", created.getJSONArray("details").getString(0))
        assertThrows(IllegalArgumentException::class.java) { original.copy(title = " ").body(null) }
    }

    @Test fun profileWindowAndLifetimeStreaksAreIndependent() {
        val data = JSONObject("""{
            "daily":[{"date":"2025-01-01","tokens":2},{"date":"2025-01-02","tokens":4},
              {"date":"2025-01-03","tokens":5000000000},{"date":"invalid","tokens":1},
              {"date":"2026-02-27","tokens":2},{"date":"2026-02-28","tokens":3}],
            "models":[{"model":"a","inputTokens":40},{"model":"b","inputTokens":2,"outputTokens":44}]
        }""")
        val today = LocalDate.of(2026,3,1)
        val stats = UsageStats.from(data, today)
        assertEquals(30, stats.daily.size)
        assertEquals(listOf(2L,3L,0L), stats.daily.takeLast(3))
        assertEquals(5L, stats.daily.sum())
        assertEquals(5_000_000_000L, stats.peak)
        assertEquals(3, stats.longest)
        assertEquals(2, stats.streak)
        assertEquals(0, UsageStats.from(data, today.plusDays(1)).streak)
        assertEquals("b", stats.top.first().getString("model"))
    }
}
