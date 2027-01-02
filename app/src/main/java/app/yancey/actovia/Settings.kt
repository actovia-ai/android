package app.yancey.actovia

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal val SettingsState.ready get() = snapshot != null && !saving && !loading

@Composable
internal fun Settings(session: SessionModel, state: SettingsState, pair: () -> Unit) {
    val page = state.page
    val work = state.work
    val colors = MaterialTheme.colorScheme
    val saved = rememberSaveableStateHolder()
    fun back() {
        if (state.page == null) work.closeSettings() else state.open(null)
    }
    BackHandler(onBack = ::back)
    Box(Modifier.fillMaxSize().background(colors.surfaceContainerLow), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 660.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (page != null) Action(Icons.AutoMirrored.Rounded.ArrowBack, R.string.back, click = ::back)
                Text(stringResource(page?.title ?: R.string.settings),
                    Modifier.weight(1f).padding(start = if (page == null) 12.dp else 4.dp).semantics { heading() },
                    style = if (page == null) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
                if (page == null) Action(Icons.Rounded.Close, R.string.back, click = ::back)
                else if (page != SettingsPage.Notifications) {
                    Action(ImageVector.vectorResource(R.drawable.ic_retry), R.string.refresh,
                        enabled = !state.loading && !state.saving, click = state::reload)
                }
            }
            Box(Modifier.height(3.dp)) {
                if (state.loading || state.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            state.error?.let {
                Surface(Modifier.padding(horizontal = 16.dp), color = colors.errorContainer,
                    shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 4,
                            overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = state::reload) { Text(stringResource(R.string.retry)) }
                        Action(Icons.Rounded.Close, R.string.clear) { state.error = null }
                    }
                }
            }
            saved.SaveableStateProvider(page?.name ?: "hub") {
                LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp, top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (page) {
                        null -> hub(session, state)
                        SettingsPage.Theme -> item { ThemeSettings(session) }
                        SettingsPage.Tone -> item { ToneSettings(state) }
                        SettingsPage.Notifications -> item { NotificationSettings(work) }
                        SettingsPage.Connection -> item {
                            SettingsGroup { ConnectionSettings(session, work, pair) }
                            GroupTitle(R.string.notifications)
                            NotificationSettings(work)
                        }
                        SettingsPage.Tools -> toolsPage(state)
                        SettingsPage.Skills -> skillsPage(state)
                        SettingsPage.Mcp -> mcpPage(state)
                        SettingsPage.Personality -> item { PersonalityPage(state) }
                        SettingsPage.Memory -> memoryPage(state)
                        SettingsPage.Providers -> item { ProviderPage(state) }
                        SettingsPage.Profile -> item { ProfilePage(state) }
                        SettingsPage.Backup -> item { BackupPage(state) }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.hub(session: SessionModel, state: SettingsState) {
    val needs = state.secrets?.optJSONArray("needsReentry")
    if (state.secrets?.string("encryption") == "unavailable") item { Hint(R.string.notice_encryption) }
    if (needs != null && needs.length() > 0) item {
        SettingsGroup {
            Hint(R.string.notice_keys)
            repeat(needs.length()) { i ->
                val path = needs.optString(i)
                val provider = providersList.find { it.key != null && path == "providers.${it.key}" }
                TextButton(onClick = {
                    if (provider != null) {
                        state.selected = provider.name
                        state.model = null
                        state.open(SettingsPage.Providers)
                    } else state.open(SettingsPage.Mcp)
                }, enabled = provider != null || path.startsWith("mcp"), modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(provider?.name ?: path)
                }
            }
        }
    }
    SettingsPage.entries.groupBy { it.group }.forEach { (title, pages) ->
        item(key = title) {
            GroupTitle(title)
            SettingsGroup {
                pages.forEachIndexed { i, page ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 54.dp))
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { state.open(page) }
                        .heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(ImageVector.vectorResource(page.icon), null, Modifier.size(22.dp))
                        Text(stringResource(page.title), Modifier.weight(1f).padding(start = 16.dp))
                        if (page == SettingsPage.Connection) {
                            Text(state.work.computer.name, Modifier.fillMaxWidth(.48f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (page == SettingsPage.Tone) {
                            Text(stringResource(state.work.tone.title), Modifier.padding(end = 8.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            state.work.tone.Swatch()
                        }
                        if (page == SettingsPage.Theme) {
                            Text(stringResource(session.theme.title), Modifier.padding(end = 8.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.padding(start = 5.dp).size(19.dp),
                            tint = MaterialTheme.colorScheme.outline)
                    }
                }
                if (title == R.string.general) {
                    HorizontalDivider(Modifier.padding(start = 54.dp))
                    SettingSwitch(R.string.haptics, session.haptics, icon = R.drawable.ic_haptic, change = session::changeHaptics)
                }
            }
        }
    }
}

@Composable
internal fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(18.dp)) {
        Column(content = content)
    }
}

@Composable
internal fun GroupTitle(title: Int) {
    Text(stringResource(title), Modifier.padding(start = 8.dp, top = 10.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Hint(text: Int) {
    Text(stringResource(text), Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SettingSwitch(title: Int, value: Boolean, enabled: Boolean = true, detail: String? = null,
                           icon: Int? = null, change: (Boolean) -> Unit) {
    val feedback = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().toggleable(value, enabled, role = Role.Switch) {
        if (title != R.string.haptics || it) {
            feedback.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        }
        change(it)
    }.heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(ImageVector.vectorResource(icon), null, Modifier.padding(end = 16.dp).size(22.dp))
        SettingText(stringResource(title), detail)
        Switch(value, null, enabled = enabled)
    }
}

@Composable
internal fun RowScope.SettingText(title: String, detail: String? = null) {
    Column(Modifier.weight(1f).padding(end = 10.dp)) {
        Text(title)
        if (!detail.isNullOrBlank()) Text(detail, Modifier.padding(top = 3.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SettingValue(title: Int, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SettingText(stringResource(title))
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun Picker(label: Int, value: String, options: Map<String, String>, enabled: Boolean = true, change: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.Button) { menu = true }
            .heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(1f))
            Text(options[value] ?: value, Modifier.widthIn(max = 165.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.Rounded.ArrowDropDown, null)
        }
        if (options.size > 12) {
            if (menu) SearchablePicker(label, value, options, { menu = false }) { menu = false; change(it) }
        } else DropdownMenu(menu, { menu = false }, Modifier.heightIn(max = 360.dp)) {
            options.forEach { (key, text) ->
                DropdownMenuItem(text = { Text(text) }, trailingIcon = {
                    if (value == key) Icon(Icons.Rounded.Check, null)
                }, onClick = { menu = false; change(key) })
            }
        }
    }
}

// A provider catalog can contain hundreds of models, with several IDs sharing a display name.
@Composable
private fun SearchablePicker(label: Int, value: String, options: Map<String, String>,
                             dismiss: () -> Unit, choose: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val matching = remember(options, query) {
        val term = query.trim()
        options.entries.filter { (id, name) -> name.contains(term, true) || id.contains(term, true) }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(label)) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.search)) }, singleLine = true,
                    shape = RoundedCornerShape(14.dp))
                if (matching.isEmpty()) Hint(R.string.no_models_found)
                LazyColumn(Modifier.heightIn(max = 390.dp)) {
                    items(matching, key = { it.key }) { (id, name) ->
                        Row(Modifier.fillMaxWidth().clickable { choose(id) }.heightIn(min = 52.dp)
                            .padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            SettingText(name, id.takeIf { it != name })
                            if (value == id) Icon(Icons.Rounded.Check, null)
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun SettingsField(label: Int, value: String, enabled: Boolean, lines: Int = 1,
                           keyboard: KeyboardType = KeyboardType.Text, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        keyboardOptions = if (keyboard == KeyboardType.Text) KeyboardOptions.Default else
            KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false,
                hintLocales = androidx.compose.ui.text.intl.LocaleList("en-US")),
        label = { Text(stringResource(label)) }, enabled = enabled, singleLine = lines == 1, minLines = lines,
        maxLines = if (lines == 1) 1 else 10, shape = RoundedCornerShape(14.dp))
}
