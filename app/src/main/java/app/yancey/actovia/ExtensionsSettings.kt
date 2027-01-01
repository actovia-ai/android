package app.yancey.actovia

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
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

private data class Tool(val name: String, val title: Int, val summary: Int)
private val tools = listOf(
    R.string.tools_web to listOf(
        Tool("weather", R.string.tool_weather, R.string.tool_weather_hint),
        Tool("web_search", R.string.tool_web_search, R.string.tool_web_search_hint),
        Tool("web_fetch", R.string.tool_web_fetch, R.string.tool_web_fetch_hint),
        Tool("browser_use", R.string.tool_browser_use, R.string.tool_browser_use_hint)
    ),
    R.string.tools_filesystem to listOf(
        Tool("terminal", R.string.tool_terminal, R.string.tool_terminal_hint),
        Tool("read_file", R.string.tool_read_file, R.string.tool_read_file_hint),
        Tool("write_file", R.string.tool_write_file, R.string.tool_write_file_hint),
        Tool("edit_file", R.string.tool_edit_file, R.string.tool_edit_file_hint),
        Tool("list_directory", R.string.tool_list_directory, R.string.tool_list_directory_hint),
        Tool("find_files", R.string.tool_find_files, R.string.tool_find_files_hint),
        Tool("grep", R.string.tool_grep, R.string.tool_grep_hint)
    ),
    R.string.tools_aidata to listOf(
        Tool("image_generation", R.string.tool_image_generation, R.string.tool_image_generation_hint),
        Tool("search_knowledge_base", R.string.tool_search_knowledge_base, R.string.tool_search_knowledge_base_hint),
        Tool("update_memory", R.string.tool_update_memory, R.string.tool_update_memory_hint),
        Tool("recall", R.string.tool_recall, R.string.tool_recall_hint),
        Tool("manage_schedule", R.string.tool_manage_schedule, R.string.tool_manage_schedule_hint)
    ),
    R.string.tools_maps to listOf(
        Tool("map_itinerary", R.string.tool_map_itinerary, R.string.tool_map_itinerary_hint)
    )
)

private val toolTitles = tools.flatMap { it.second }.associate { it.name to it.title }
internal fun toolTitle(name: String) = toolTitles[name]

internal fun LazyListScope.toolsPage(state: SettingsState) {
    val row = state.snapshot ?: return
    val disabled = try { disabledTools(row.column("tools")) } catch (_: UnreadableSettings) {
        item { Hint(R.string.unreadable) }
        return
    }
    item { Hint(R.string.tools_intro) }
    tools.forEach { (group, list) ->
        item(key = group) {
            GroupTitle(group)
            SettingsGroup {
                list.forEachIndexed { index, tool ->
                    if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp))
                    SettingSwitch(tool.title, tool.name !in disabled, state.ready, stringResource(tool.summary)) {
                        state.tool(tool.name, it)
                    }
                }
            }
        }
    }
    item { Hint(R.string.tools_configureoncomputer) }
    val extra = disabled.distinct() - tools.flatMap { it.second }.map { it.name }.toSet()
    if (extra.isNotEmpty()) item {
        GroupTitle(R.string.tools_unknowntitle)
        Text(extra.joinToString(", "), Modifier.padding(horizontal = 12.dp))
        Hint(R.string.tools_unknownfooter)
    }
}

internal fun LazyListScope.skillsPage(state: SettingsState) {
    item { Hint(R.string.skills_desktoponly) }
    val rows = state.skills ?: return
    if (rows.isEmpty()) item { Hint(R.string.skills_empty) }
    items(rows, key = { it.getString("slug") }) { skill ->
        val installed = skill.optLong("installedAt").takeIf { it > 0 }?.let {
            java.text.DateFormat.getDateInstance().format(java.util.Date(it))
        }
        SettingsGroup {
            ExtensionSwitch(state, skill, skill.string("displayName") ?: skill.getString("slug"),
                listOfNotNull(skill.string("version"), skill.string("source"), installed).joinToString(" · "))
        }
    }
}

internal fun LazyListScope.mcpPage(state: SettingsState) {
    item { Hint(R.string.mcp_desktoponly) }
    val rows = state.servers ?: return
    if (rows.isEmpty()) item { Hint(R.string.mcp_empty) }
    items(rows, key = { it.getString("id") }) { server ->
        val name = server.optString("name")
        val list = state.serverTools[name].orEmpty()
        var expanded by remember { mutableStateOf(false) }
        SettingsGroup {
            ExtensionSwitch(state, server, name, listOfNotNull(server.string("transportType"),
                server.string("description")).joinToString(" · "))
            if (list.isNotEmpty()) {
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.padding(horizontal = 6.dp)) {
                    Text(stringResource(R.string.mcp_tools) + " (${list.size})")
                    Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null)
                }
                if (expanded) list.forEach { tool ->
                    HorizontalDivider(Modifier.padding(start = 16.dp))
                    Row(Modifier.padding(16.dp)) { SettingText(tool.optString("name"), tool.string("description")) }
                }
            }
        }
    }
}

@Composable
private fun ExtensionSwitch(state: SettingsState, row: JSONObject, title: String, detail: String) {
    val active = row.optBoolean("isActive")
    val ready = !state.loading && !state.saving
    Row(Modifier.fillMaxWidth().toggleable(active, ready, role = Role.Switch) { state.toggle(row, it) }
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingText(title, detail)
        Switch(active, null, enabled = ready)
    }
}
