package app.yancey.actovia

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

@Composable
internal fun PersonalityPage(state: SettingsState) {
    val settings = state.snapshot ?: return
    val base = try { settings.column("personality") } catch (_: UnreadableSettings) {
        Hint(R.string.unreadable)
        return
    }
    val edits = state.personalityDraft
    fun original(key: String, fallback: String) =
        (if (key == "interactiveUIIntensity") settings else base).string(key) ?: fallback
    fun value(key: String, fallback: String = "") = edits[key] ?: original(key, fallback)
    fun set(key: String, new: String, fallback: String = "") {
        if (new == original(key, fallback)) edits.remove(key) else edits[key] = new
    }
    val styles = mapOf(
        "default" to stringResource(R.string.persona_basestyle_options_default),
        "professional" to stringResource(R.string.persona_basestyle_options_professional),
        "friendly" to stringResource(R.string.persona_basestyle_options_friendly),
        "candid" to stringResource(R.string.persona_basestyle_options_candid),
        "quirky" to stringResource(R.string.persona_basestyle_options_quirky),
        "efficient" to stringResource(R.string.persona_basestyle_options_efficient),
        "cynical" to stringResource(R.string.persona_basestyle_options_cynical))
    val levels = mapOf("default" to stringResource(R.string.persona_level_default),
        "more" to stringResource(R.string.persona_level_more), "less" to stringResource(R.string.persona_level_less))
    val active = state.ready
    GroupTitle(R.string.persona_sections_aboutyou)
    SettingsGroup {
        SettingsField(R.string.persona_nickname, value("nickname"), active) { set("nickname", it) }
        SettingsField(R.string.persona_occupation, value("occupation"), active) { set("occupation", it) }
        SettingsField(R.string.persona_aboutyou, value("aboutYou"), active, 3) { set("aboutYou", it) }
        Spacer(Modifier.height(6.dp))
    }
    GroupTitle(R.string.persona_sections_style)
    SettingsGroup {
        Picker(R.string.persona_basestyle, value("baseStyle", "default"), styles, active) { set("baseStyle", it, "default") }
        listOf("warm" to R.string.persona_warm, "enthusiastic" to R.string.persona_enthusiastic,
            "headersAndLists" to R.string.persona_headersandlists, "emoji" to R.string.persona_emoji).forEach { (key, label) ->
            HorizontalDivider(Modifier.padding(start = 16.dp))
            Picker(label, value(key, "default"), levels, active) { set(key, it, "default") }
        }
        HorizontalDivider(Modifier.padding(start = 16.dp))
        Picker(R.string.persona_interactiveui, value("interactiveUIIntensity", "auto"),
            mapOf("auto" to stringResource(R.string.persona_interactiveui_options_auto),
                "more" to levels.getValue("more"), "less" to levels.getValue("less"),
                "off" to stringResource(R.string.persona_interactiveui_options_off)), active) {
            set("interactiveUIIntensity", it, "auto")
        }
        Hint(R.string.persona_interactiveui_description)
    }
    GroupTitle(R.string.persona_sections_instructions)
    SettingsGroup {
        SettingsField(R.string.persona_custominstructions, value("customInstructions"), active, 4) { set("customInstructions", it) }
        Spacer(Modifier.height(6.dp))
    }
    SaveSettings(active && edits.isNotEmpty(), state::savePersonality)
}

private val sections = linkedMapOf("profile" to R.string.mem_sectiongroups_profile,
    "topic" to R.string.mem_sectiongroups_topic, "person" to R.string.mem_sectiongroups_person)

internal fun LazyListScope.memoryPage(state: SettingsState) {
    val row = state.snapshot ?: return
    val options = row.optJSONObject("memory")
    if (options == null && !row.isNull("memory")) item { Hint(R.string.unreadable) }
    else item {
        Hint(R.string.mem_appliestocomputer)
        GroupTitle(R.string.mem_sections_memory)
        SettingsGroup {
            SettingSwitch(R.string.mem_autocapture, options?.optBoolean("autoCapture", true) ?: true, state.ready,
                stringResource(R.string.mem_autocapture_description)) { state.memoryOption("autoCapture", it) }
            HorizontalDivider(Modifier.padding(start = 16.dp))
            SettingSwitch(R.string.mem_useinchat, options?.optBoolean("useInChat", true) ?: true, state.ready,
                stringResource(R.string.mem_useinchat_description)) { state.memoryOption("useInChat", it) }
        }
        GroupTitle(R.string.mem_sections_context)
        SettingsGroup {
            val enabled = options?.optBoolean("lcmEnabled", true) ?: true
            SettingSwitch(R.string.mem_lcmenabled, enabled, state.ready, stringResource(R.string.mem_lcmenabled_description)) {
                state.memoryOption("lcmEnabled", it)
            }
            if (enabled) {
                MemoryLimit(state, "contextWindowPercent", R.string.mem_contextwindowpercent,
                    R.string.mem_contextwindowpercent_description, options?.optInt("contextWindowPercent", 40) ?: 40, 30..95)
                MemoryLimit(state, "freshTailSize", R.string.mem_freshtailsize,
                    R.string.mem_freshtailsize_description, options?.optInt("freshTailSize", 6) ?: 6, 2..24)
            }
        }
    }
    item {
        var adding by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { GroupTitle(R.string.mem_storedmemoriesheading) }
            Action(Icons.Rounded.Add, R.string.mem_newtitle, state.ready) { adding = true }
        }
        if (adding) EditMemory(state, null) { adding = false }
    }
    val entries = state.memories ?: return
    if (entries.isEmpty()) item { Hint(R.string.mem_emptytitle) }
    val groups = entries.groupBy { if (it.optBoolean("isActive", true)) it.optString("section") else "" }
    (sections.keys + groups.keys + "").distinct().sortedBy { it.isEmpty() }.forEach { section ->
        val rows = groups[section] ?: return@forEach
        item {
            val label = sections[section]
            when {
                label != null -> GroupTitle(label)
                section.isEmpty() -> Text(stringResource(R.string.mem_disabledheading, rows.size.toString()),
                    Modifier.padding(8.dp), style = MaterialTheme.typography.labelLarge)
                else -> Text(section)
            }
        }
        items(rows, key = { it.getString("id") }) { entry ->
            var editing by remember { mutableStateOf(false) }
            val active = entry.optBoolean("isActive", true)
            SettingsGroup {
                Row(Modifier.fillMaxWidth().clickable { editing = true }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SettingText(entry.optString("key"), entry.string("summary"))
                    Switch(active, { state.toggle(entry, it) }, enabled = state.ready)
                }
            }
            if (editing) EditMemory(state, entry) { editing = false }
        }
    }
}

@Composable
private fun MemoryLimit(state: SettingsState, field: String, label: Int, hint: Int, value: Int, range: IntRange) {
    var level by remember(value, state.saving) { mutableFloatStateOf(value.coerceIn(range).toFloat()) }
    Column(Modifier.padding(horizontal = 14.dp)) {
        SettingValue(label, level.toInt().toString() + if (field == "contextWindowPercent") "%" else "")
        Slider(level, { level = kotlin.math.round(it) }, enabled = state.ready,
            valueRange = range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished = { if (level.toInt() != value) state.memoryOption(field, level.toInt()) })
        Hint(hint)
    }
}

@Composable
private fun EditMemory(state: SettingsState, item: JSONObject?, close: () -> Unit) {
    var draft by remember(item) { mutableStateOf(item?.let { MemoryDraft(it) }
        ?: MemoryDraft("profile", "", "", emptyList())) }
    var delete by remember { mutableStateOf(false) }
    val enabled = state.ready
    AlertDialog(onDismissRequest = close,
        title = { Text(stringResource(if (item == null) R.string.mem_newtitle else R.string.mem_edittitle)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (item == null) Picker(R.string.mem_sectionpicker, draft.section,
                    sections.mapValues { stringResource(it.value) }, enabled) { draft = draft.copy(section = it) }
                SettingsField(R.string.mem_title, draft.title, enabled) { draft = draft.copy(title = it) }
                SettingsField(R.string.mem_detail_summarylabel, draft.summary, enabled, 2) { draft = draft.copy(summary = it) }
                draft.details.forEachIndexed { index, detail ->
                    SettingsField(R.string.mem_detail_detailslabel, detail, enabled, 2) { next ->
                        draft = draft.copy(details = draft.details.toMutableList().apply { set(index, next) })
                    }
                }
                TextButton(onClick = { draft = draft.copy(details = draft.details + "") }, enabled = enabled) {
                    Text(stringResource(R.string.mem_add_detail))
                }
                if (item != null) {
                    val active = item.optBoolean("isActive", true)
                    Row {
                        TextButton(onClick = { state.toggle(item, !active); close() }, enabled = enabled) {
                            Text(stringResource(if (active) R.string.mem_disablelabel else R.string.mem_restorelabel))
                        }
                        TextButton(onClick = { delete = true }, enabled = enabled) {
                            Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { state.saveMemory(item, draft, close) }, enabled = enabled && draft.title.isNotBlank()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } })
    if (delete && item != null) Confirm(R.string.delete, stringResource(R.string.mem_delete, item.optString("key")),
        { delete = false }) { state.deleteMemory(item, close) }
}
