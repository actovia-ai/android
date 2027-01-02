package app.yancey.actovia

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun Home(work: Workspace, settings: () -> Unit) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var newGroup by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<ThreadRef?>(null) }
    var delete by remember { mutableStateOf<ThreadRef?>(null) }
    fun close() {
        focus.clearFocus()
        if (!drawer.isClosed) scope.launch { drawer.close() }
    }
    fun create() {
        if (work.groups) newGroup = true else {
            work.newChat()
            close()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 760.dp
        val room = work.room
        val sidebar: @Composable () -> Unit = {
            Sidebar(work, settings, ::create, { rename = it }, { delete = it }) {
                work.select(it)
                close()
            }
        }
        val content: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                ChatHeader(work, wide, { focus.clearFocus(); scope.launch { drawer.open() } },
                    { rename = it }, { delete = it })
                if (room != null) key(room) { Conversation(room) }
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(316.dp)) { sidebar() }
                VerticalDivider()
                Box(Modifier.weight(1f)) { content() }
            }
        } else {
            BackHandler(enabled = drawer.isOpen || room?.fresh == false) {
                if (drawer.isOpen) close() else scope.launch { drawer.open() }
            }
            LaunchedEffect(drawer.currentValue) {
                if (drawer.isClosed) focus.clearFocus() else work.refreshScheduledChatIds()
            }
            val width = (maxWidth - 48.dp).coerceAtMost(360.dp)
            ModalNavigationDrawer(
                drawerState = drawer,
                drawerContent = {
                    ModalDrawerSheet(
                        modifier = Modifier.width(width),
                        windowInsets = WindowInsets(0),
                        drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) { sidebar() }
                },
                content = content
            )
        }
    }

    if (newGroup) EditName(R.string.new_group, "", 200, { newGroup = false }) {
        work.createGroup(it)
        close()
    }
    rename?.let { thread ->
        EditName(R.string.rename, thread.title, 500, { rename = null }) { work.edit(thread, name = it) }
    }
    delete?.let { thread ->
        Confirm(R.string.delete, stringResource(if (thread.group) R.string.delete_group else R.string.delete_chat,
            thread.title), { delete = null }) { work.delete(thread) }
    }
}

@Composable
private fun ChatHeader(work: Workspace, wide: Boolean, open: () -> Unit,
                       rename: (ThreadRef) -> Unit, delete: (ThreadRef) -> Unit) {
    val room = work.room
    val ref = room?.ref
    var expanded by remember(ref?.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (!wide) Action(ImageVector.vectorResource(R.drawable.ic_panel), R.string.chats, click = open)
        Box(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            val existing = room != null && !room.fresh
            Row(
                Modifier.clip(RoundedCornerShape(12.dp))
                    .then(if (existing) Modifier.clickable(onClickLabel = stringResource(R.string.more)) {
                        expanded = true
                    } else Modifier)
                    .heightIn(min = 48.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(ref?.title?.ifBlank { null } ?: stringResource(R.string.app_name),
                    Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (existing) Icon(ImageVector.vectorResource(R.drawable.ic_down), null,
                    Modifier.padding(start = 4.dp).size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (expanded && room != null) {
                ThreadMenu(work, room.ref, { expanded = false }, rename, delete, room)
            }
        }
        if (!wide || work.groups) {
            Action(ImageVector.vectorResource(R.drawable.ic_compose), R.string.new_chat) { work.newChat() }
        }
    }
}

@Composable
private fun Sidebar(work: Workspace, settings: () -> Unit, create: () -> Unit,
                    rename: (ThreadRef) -> Unit, delete: (ThreadRef) -> Unit, onSelect: (ThreadRef) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val entries by remember(work) { derivedStateOf { work.sidebarRows() } }
    val favorites = remember(entries, work.groups, work.query) {
        if (!work.groups && work.query.isBlank()) entries.filter { it.favorite } else emptyList()
    }
    val recent = remember(entries, favorites) {
        if (favorites.isEmpty()) entries else entries.filterNot { it.favorite }
    }
    val list = rememberLazyListState()
    LaunchedEffect(work.query, work.groups) { list.scrollToItem(0) }

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.surfaceContainerLow).safeDrawingPadding()) {
        val compact = maxHeight < 420.dp
        val tabWidth = (maxWidth - 24.dp) / 2
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            if (!compact) Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OdyMark(30)
                Text(stringResource(R.string.app_name), Modifier.weight(1f).padding(start = 10.dp),
                    style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                NewThreadButton(work.groups, create)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SearchField(work.query, { work.search(it) }, Modifier.weight(1f))
                if (compact) {
                    NewThreadButton(work.groups, create)
                    Action(ImageVector.vectorResource(R.drawable.ic_settings), R.string.settings, click = settings)
                }
            }
            Row(Modifier.fillMaxWidth().selectableGroup().padding(top = 4.dp)) {
                for (group in listOf(false, true)) {
                    val active = work.groups == group
                    val color by animateColorAsState(if (active) colors.onSurface else colors.onSurfaceVariant,
                        label = "Workspace tab")
                    val tabLabel = stringResource(if (group) R.string.philharmonic else R.string.chats)
                    Box(Modifier.weight(1f).heightIn(min = 48.dp)
                        .selectable(selected = active, role = Role.Tab) {
                            focus.clearFocus()
                            if (!active) work.search("", group)
                        }, contentAlignment = Alignment.Center) {
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (LocalDensity.current.fontScale <= 1.15f && tabWidth >= 139.dp) {
                                Icon(ImageVector.vectorResource(if (group) R.drawable.ic_team else R.drawable.ic_chats),
                                    null, Modifier.size(18.dp), tint = color)
                                Spacer(Modifier.width(7.dp))
                            }
                            Text(tabLabel, color = color, style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth()) {
                HorizontalDivider()
                val indicator by androidx.compose.animation.core.animateDpAsState(
                    if (work.groups) tabWidth else 0.dp, label = "Workspace indicator")
                Box(Modifier.offset { IntOffset(indicator.roundToPx(), 0) }.fillMaxWidth(.5f)
                    .height(2.dp).background(colors.primary, CircleShape))
            }
            val fadeColors = remember(colors) {
                listOf(colors.surfaceContainerLow.copy(alpha = 0f), colors.surfaceContainerLow)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().drawWithContent {
                drawContent()
                if (list.canScrollForward) {
                    drawRect(Brush.verticalGradient(fadeColors, startY = size.height - 20.dp.toPx(), endY = size.height))
                }
            }, state = list,
                contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp)) {
                // The first key stays stable while favorites load, so the list keeps its top anchor.
                if (favorites.isNotEmpty()) {
                    item(key = "section:first") { SectionLabel(R.string.favorites, work) }
                    items(favorites, key = { it.id }) { thread ->
                        ThreadRow(work, thread, onSelect, rename, delete)
                    }
                }
                if (recent.isNotEmpty() || favorites.isEmpty()) {
                    item(key = if (favorites.isEmpty()) "section:first" else "section:recent") {
                        val label = when {
                            work.query.isNotBlank() -> R.string.results
                            work.groups -> R.string.groups
                            else -> R.string.recents
                        }
                        SectionLabel(label, if (favorites.isEmpty()) work else null)
                    }
                    items(recent, key = { it.id }) { thread ->
                        ThreadRow(work, thread, onSelect, rename, delete)
                    }
                }
                if (entries.isEmpty() && !work.loading) item {
                    Text(stringResource(if (work.query.isNotBlank()) R.string.no_results else R.string.no_chats),
                        Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant)
                }
                if (work.index.cursor != null) item {
                    TextButton(onClick = { work.refresh(older = true) }, enabled = !work.loading) {
                        Text(stringResource(R.string.older_chats))
                    }
                }
            }
            if (!compact) {
                HorizontalDivider(Modifier.padding(horizontal = 6.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClick = settings).heightIn(min = 62.dp)
                    .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(ImageVector.vectorResource(R.drawable.ic_computer), null, Modifier.size(20.dp))
                    Text(work.computer.name, Modifier.weight(1f).padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(ImageVector.vectorResource(R.drawable.ic_settings), stringResource(R.string.settings),
                        Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun NewThreadButton(group: Boolean, create: () -> Unit) {
    IconButton(onClick = create) {
        Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(ImageVector.vectorResource(R.drawable.ic_compose),
                stringResource(if (group) R.string.new_group else R.string.new_chat),
                Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onTertiary)
        }
    }
}

@Composable
private fun SearchField(query: String, search: (String) -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyMedium
    BasicTextField(query, search, modifier.padding(horizontal = 4.dp),
        singleLine = true, textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        decorationBox = { field ->
            Row(Modifier.heightIn(min = 48.dp).background(colors.surfaceContainer, RoundedCornerShape(16.dp))
                .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(horizontal = 9.dp, vertical = 8.dp)) {
                    if (query.isEmpty()) Text(stringResource(R.string.search), style = style, color = colors.onSurfaceVariant)
                    field()
                }
                if (query.isNotEmpty()) Action(Icons.Rounded.Close, R.string.clear) { search("") }
            }
        })
}

@Composable
private fun SectionLabel(label: Int, refresh: Workspace?) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 10.dp).heightIn(min = 42.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (label == R.string.favorites) {
            Icon(Icons.Rounded.Star, null, Modifier.size(16.dp), tint = colors.secondary)
            Spacer(Modifier.width(5.dp))
        }
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant)
        if (refresh != null) {
            if (refresh.loading) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else IconButton(onClick = { refresh.refresh() }) {
                Icon(ImageVector.vectorResource(R.drawable.ic_retry), stringResource(R.string.refresh),
                    Modifier.size(17.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ThreadRow(work: Workspace, item: ThreadRef, onSelect: (ThreadRef) -> Unit,
                      rename: (ThreadRef) -> Unit, delete: (ThreadRef) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val current = work.room?.ref?.id == item.id
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (current) colors.primaryContainer else Color.Transparent)
            .semantics { selected = current }
            .combinedClickable(onClick = { onSelect(item) }, onLongClickLabel = stringResource(R.string.more),
                onLongClick = { expanded = true })
            .heightIn(min = 48.dp).padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = if (current) 0.dp else 10.dp, top = 9.dp, bottom = 9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title.ifBlank { stringResource(R.string.untitled) },
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (current) FontWeight.Medium else FontWeight.Normal,
                        color = if (current) colors.onPrimaryContainer else colors.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!item.group && item.id in work.scheduledChatIds) {
                        Icon(Icons.Rounded.DateRange, stringResource(R.string.scheduled),
                            Modifier.padding(start = 6.dp).size(18.dp), tint = colors.secondary)
                    }
                }
                item.snippet?.takeIf { it.isNotBlank() }?.let {
                    Text(it, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (current) Action(Icons.Rounded.MoreVert, R.string.more) { expanded = true }
        }
        if (expanded) ThreadMenu(work, item, { expanded = false }, rename, delete)
    }
}

@Composable
private fun ThreadMenu(work: Workspace, item: ThreadRef, dismiss: () -> Unit,
                       rename: (ThreadRef) -> Unit, delete: (ThreadRef) -> Unit, room: Room? = null) {
    val saved = work.index.threads.any { it.id == item.id } || room?.loaded == true
    DropdownMenu(expanded = true, onDismissRequest = dismiss) {
        Text(item.title.ifBlank { stringResource(R.string.untitled) },
            Modifier.widthIn(max = 270.dp).heightIn(max = 156.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.titleSmall, overflow = TextOverflow.Ellipsis)
        HorizontalDivider()
        if (room != null) DropdownMenuItem(
            text = { Text(stringResource(R.string.refresh)) },
            leadingIcon = { Icon(ImageVector.vectorResource(R.drawable.ic_retry), null, Modifier.size(19.dp)) },
            enabled = !room.busy && !room.loading,
            onClick = { dismiss(); room.load() }
        )
        if (saved && !item.group && work.query.isBlank()) DropdownMenuItem(
            text = { Text(stringResource(if (item.favorite) R.string.unfavorite else R.string.favorite)) },
            leadingIcon = { Icon(Icons.Rounded.Star, null, Modifier.size(20.dp)) },
            onClick = { dismiss(); work.edit(item, favorite = !item.favorite) }
        )
        if (saved) DropdownMenuItem(
            text = { Text(stringResource(R.string.rename)) },
            leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(20.dp)) },
            onClick = { dismiss(); rename(item) }
        )
        DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
            leadingIcon = { Icon(Icons.Rounded.Delete, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error) },
            onClick = { dismiss(); delete(item) })
    }
}
