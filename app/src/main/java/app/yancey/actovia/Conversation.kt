package app.yancey.actovia

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.text.SpannableStringBuilder
import android.text.Spannable
import android.text.method.LinkMovementMethod
import android.text.style.LineHeightSpan
import androidx.core.net.toUri
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import java.util.Base64
import android.text.Spanned
import android.widget.TextView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.core.MarkwonTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun Conversation(room: Room) {
    val scroll = rememberLazyListState()
    val renderer = rememberMarkdownRenderer()
    val feedback = androidx.compose.ui.platform.LocalHapticFeedback.current
    val nearBottom = with(LocalDensity.current) { 24.dp.roundToPx() }
    val scope = rememberCoroutineScope()
    val atEnd by remember(nearBottom) { derivedStateOf { scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset < nearBottom } }
    val rows = remember(room.lines, room.olderSources) { room.lines.transcript(room.olderSources).asReversed() }
    val speech = rememberReadAloud(room, renderer)
    var panel by remember(room) { mutableStateOf<TurnPanel?>(null) }
    val active = room.running || room.busy
    panel?.let { selection ->
        val turn = rows.firstOrNull { it.id == selection.id }
        if (turn == null || room.approvals.isNotEmpty()) {
            LaunchedEffect(selection) { panel = null }
        } else TurnDetails(turn, selection, active && rows.firstOrNull()?.id == turn.id,
            expand = { room.expand(it) }, close = { panel = null })
    }
    val comparisons = remember(rows) { rows.filter { it.body.firstOrNull()?.attempt == "comparing" }.map { it.id }.toSet() }
    val canChange = !room.busy && !room.running && room.loaded && !room.loading && !room.ref.group
    val canRetry = canChange && rows.any { it.role == "user" }
    Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
        if (room.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (room.loaded && rows.isEmpty() && !room.loading && !room.busy) {
                Column(Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    OdyMark(56)
                    Spacer(Modifier.height(14.dp))
                    Text(stringResource(if (room.ref.group) R.string.group_hint else R.string.ask),
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center)
                }
            }
            // Reverse layout anchors the latest token at the bottom without scrolling on every frame.
            LazyColumn(
                Modifier.fillMaxSize(), state = scroll, reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Top),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 6.dp)
            ) {
                if (active && rows.firstOrNull()?.liveSteps() != true) item(key = "thinking") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.working), Modifier.padding(start = 10.dp),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                itemsIndexed(rows, key = { _, turn -> turn.id }, contentType = { _, turn -> turn.role }) { index, turn ->
                    val latest = index == 0
                    val choose = canChange && turn.run in comparisons &&
                        rows.firstOrNull { it.run == turn.run }?.id == turn.id
                    TurnContent(
                        turn, renderer, active && latest,
                        showAuthor = rows.getOrNull(index + 1)?.role != turn.role,
                        expand = { room.expand(it) },
                        retry = if (canRetry && latest && turn.role != "user") room::regenerate else null,
                        choose = if (choose) ({ room.choose(turn.run) }) else null,
                        api = room.api, chat = room.ref.id, speech = speech, open = { panel = it },
                        respond = if (latest && canChange && turn.run !in comparisons && !turn.truncated &&
                            turn.body.none { it.question != null || it.attempt == "comparing" } &&
                            room.approvals.isEmpty() && !room.decoding && room.image == null && room.draft.isEmpty()) {
                            { text ->
                                room.respond(text)
                                scope.launch { scroll.scrollToItem(0) }
                            }
                        } else null
                    )
                }
                if (room.cursor != null) item {
                    TextButton(onClick = { room.load(older = true) }, enabled = !room.loading && !room.busy) {
                        Text(stringResource(R.string.older_messages))
                    }
                }
            }
            if (!atEnd) {
                FilledTonalIconButton(onClick = { scope.launch { scroll.animateScrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomCenter)) {
                    Icon(ImageVector.vectorResource(R.drawable.ic_arrow_downward), stringResource(R.string.latest))
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            room.error?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f).heightIn(max = 120.dp).verticalScroll(rememberScrollState()),
                        color = MaterialTheme.colorScheme.error)
                    Action(Icons.Rounded.Close, R.string.clear) { room.error = null }
                }
            }
            room.approvals.firstOrNull()?.let { approval ->
                key(approval.call) { ApprovalCard(approval, room) }
            }
            room.lines.lastOrNull { it.question != null }?.let { pending ->
                Text(stringResource(R.string.reply_pm), style = MaterialTheme.typography.labelMedium)
                if (pending.options.isNotEmpty()) {
                    Column(Modifier.heightIn(max = 135.dp).verticalScroll(rememberScrollState())) {
                        pending.options.forEach { option ->
                            TextButton(onClick = { room.draft = option }) { Text(option) }
                        }
                    }
                }
            }
        }
        Composer(room) {
            feedback.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
            room.send()
            scope.launch { scroll.scrollToItem(0) }
        }
    }
}

// A reversed LazyColumn also reverses siblings inside an item. Keep a turn in a single column.
@Composable
internal fun TurnContent(
    turn: ChatTurnModel,
    renderer: Markwon,
    streaming: Boolean,
    showAuthor: Boolean,
    expand: (Line) -> Unit,
    retry: (() -> Unit)?,
    choose: (() -> Unit)?,
    api: Transport? = null,
    chat: String? = null,
    speech: ReadAloud? = null,
    open: (TurnPanel) -> Unit = {},
    respond: ((String) -> Unit)? = null,
) {
    val answer = if (!streaming && !turn.truncated) respond else null
    Column {
        if (turn.steps.isNotEmpty()) {
            TimelineButton(turn, streaming && turn.liveSteps()) { open(TurnPanel(turn.id)) }
        }
        val replies = mutableListOf<RichReply>()
        val showPanel by rememberUpdatedState(open)
        val citations = remember(turn.id, turn.references, turn.sources) {
            Citations(turn.references, turn.sources) { number -> showPanel(TurnPanel(turn.id, sources = true, number)) }
        }
        var hasAuthor = false
        for ((i, line) in turn.body.withIndex()) key(line.id) {
            if (i > 0) Spacer(Modifier.height(12.dp))
            val reply = line.role == "assistant" || line.role == "pm" || line.role == "employee"
            val live = streaming && i == turn.body.lastIndex
            val content = if (reply && line.text.isNotBlank()) richContent(line.text, live) else null
            if (content != null) replies += content
            CompositionLocalProvider(LocalCitations provides citations) {
                Bubble(line, live, renderer, showAuthor && !hasAuthor, { expand(line) }, content, api, chat, answer)
            }
            if (reply) hasAuthor = true
        }
        val complete = !streaming && !turn.truncated && replies.size == turn.body.count {
            it.role != "user" && it.role != "toolResult" && it.text.isNotBlank()
        }
        val copy = if (complete) replies.joinToString("\n\n") { it.body }.takeIf { it.isNotBlank() } else null
        if (copy != null || retry != null) {
            ReplyActions(copy, retry, turn = turn, speech = speech?.takeIf { replies.any(RichReply::canSpeak) },
                onSources = { open(TurnPanel(turn.id, sources = true)) })
        }
        if (choose != null) OutlinedButton(onClick = choose) { Text(stringResource(R.string.choose)) }
        if (answer != null && complete && replies.none { reply ->
            reply.parts.any { it is ReplyPart.Code && it.language in setOf("actovia-ask", "actovia-confirm") }
        }) {
            replies.lastOrNull()?.suggestions?.takeIf { it.isNotEmpty() }?.let { Suggestions(it, answer) }
        }
    }
}

@Composable
private fun Bubble(
    line: Line, streaming: Boolean, renderer: Markwon, showAuthor: Boolean, expand: () -> Unit,
    content: RichReply?, api: Transport?, chat: String?, respond: ((String) -> Unit)?,
) {
    val user = line.role == "user"
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        if (user) {
            Column(Modifier.padding(start = 32.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh,
                    RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                .padding(horizontal = 15.dp, vertical = 10.dp)) {
                if (line.imageCount > 0) {
                    if (chat != null && api != null) AttachedImages(api, chat, line)
                    else line.picture?.let { Photo(it, 236) }
                }
                if (line.text.isNotBlank()) {
                    val answer = remember(line.text) { readableAnswer(line.text) }
                    if (answer != null) Markdown(answer, renderer) else SelectionContainer { Text(line.text) }
                }
            }
        } else if (line.role == "toolResult") {
            ToolCard(line.tool, line.result?.call, line.result, line.picture, api, chat)
        } else {
            if (showAuthor) {
                Row(Modifier.padding(bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    OdyMark(23)
                    val author = when (line.role) {
                        "pm" -> R.string.pm
                        "employee" -> R.string.employee
                        else -> R.string.app_name
                    }
                    Text(stringResource(author), Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.titleSmall)
                }
            }
            if (content != null) ReplyBody(content, renderer, streaming, line.run, respond)
        }
        if (line.needsExpansion) TextButton(onClick = expand) { Text(stringResource(R.string.full_message)) }
    }
}

@Composable
internal fun Photo(base64: String, size: Int) {
    val bitmap by produceState<android.graphics.Bitmap?>(null, base64) {
        value = null
        value = withContext(Dispatchers.Default) {
            runCatching {
                val bytes = Base64.getDecoder().decode(base64.substringAfter("base64,"))
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                options.inJustDecodeBounds = false
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1024) {
                    options.inSampleSize *= 2
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            }.getOrNull()
        }
    }
    bitmap?.let {
        Image(it.asImageBitmap(), stringResource(R.string.attached),
            Modifier.padding(6.dp).sizeIn(maxWidth = size.dp, maxHeight = size.dp).clip(RoundedCornerShape(14.dp)))
    }
}

@Composable
internal fun ReplyActions(
    text: String?, regenerate: (() -> Unit)?, code: Boolean = false,
    turn: ChatTurnModel? = null, speech: ReadAloud? = null, onSources: () -> Unit = {},
) {
    val context = LocalContext.current
    var copied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }
    val button = if (code) Modifier else Modifier.size(width = 38.dp, height = 48.dp)
    Row(if (code) Modifier else Modifier.offset(x = (-10).dp), verticalAlignment = Alignment.CenterVertically) {
        if (text != null) {
            IconButton(modifier = button, onClick = {
                val copy = turn?.copyAnswer(text, context.getString(R.string.references)) ?: text
                val clip = ClipData.newPlainText(context.getString(R.string.app_name), copy)
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                copied = true
            }) {
                Icon(if (copied) Icons.Rounded.Check else ImageVector.vectorResource(R.drawable.ic_copy),
                    stringResource(if (copied) R.string.copied else if (code) R.string.copy_code else R.string.copy_reply), Modifier.size(18.dp),
                    tint = if (copied) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (speech != null && text != null && turn != null && turn.hasAnswer) {
            SpeakButton(speech, turn.id, text, button)
        }
        if (regenerate != null) {
            IconButton(modifier = button, onClick = regenerate) {
                Icon(ImageVector.vectorResource(R.drawable.ic_retry), stringResource(R.string.regenerate),
                    Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (text != null && turn != null && turn.hasAnswer) {
            if (turn.sources.isNotEmpty()) SourceButton(turn.sources, onSources)
            turn.timestamp?.let { GeneratedTime(it) }
        }
    }
}

@Composable
internal fun rememberMarkdownRenderer(): Markwon {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    return remember(context, colors) {
        Markwon.builder(context).usePlugin(object : AbstractMarkwonPlugin() {
            override fun configureTheme(builder: MarkwonTheme.Builder) {
                builder.headingBreakHeight(0)
                    .headingTextSizeMultipliers(floatArrayOf(1.38f, 1.23f, 1.12f, 1.05f, 1f, 1f))
                    .linkColor(colors.secondary.toArgb())
                    .codeBackgroundColor(colors.surfaceContainer.toArgb())
                    .codeBlockBackgroundColor(colors.surfaceContainer.toArgb())
                    .blockQuoteColor(colors.secondary.toArgb())
            }
            override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                builder.linkResolver { view, link ->
                    val uri = link.toUri()
                    if (uri.scheme == "https" || uri.scheme == "http") {
                        runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    }
                }
            }
        }).build()
    }
}

// Markwon inserts blank lines between blocks. Shorten those lines without changing the
// source text, selectable range or the spans for links, headings and list markers.
internal fun spacedMarkdown(content: Spanned, gap: Int): Spanned {
    val formatted = SpannableStringBuilder(content)
    for (i in 1 until formatted.length) {
        if (formatted[i] == '\n' && formatted[i - 1] == '\n') {
            formatted.setSpan(LineHeightSpan.Standard(gap), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    return formatted
}

@Composable
internal fun Markdown(text: String, renderer: Markwon, compact: Boolean = false) {
    val style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    val citations = if ('【' in text) LocalCitations.current else null
    if (citations == null) {
        MarkdownText(text, renderer, style, null, null)
    } else BoxWithConstraints {
        val colors = MaterialTheme.colorScheme
        val badgeStyle = BadgeStyle(with(LocalDensity.current) { style.fontSize.toPx() }, constraints.maxWidth,
            colors.surfaceContainerHigh.toArgb(), colors.onSurface.toArgb(), colors.onSurfaceVariant.toArgb())
        MarkdownText(text, renderer, style, citations, badgeStyle)
    }
}

@Composable
private fun MarkdownText(text: String, renderer: Markwon, style: androidx.compose.ui.text.TextStyle,
    citations: Citations?, badgeStyle: BadgeStyle?) {
    val gap = with(LocalDensity.current) { (style.fontSize.toPx() * .62f).toInt().coerceAtLeast(1) }
    val formatted by produceState<Spanned?>(null, text, renderer, gap, citations, badgeStyle) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val parsed = renderer.toMarkdown(text)
                val body = if (citations == null || badgeStyle == null) parsed
                    else citationSpans(parsed, citations, badgeStyle)
                spacedMarkdown(body, gap)
            }.getOrNull()
        }
    }
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkColor = MaterialTheme.colorScheme.secondary.toArgb()
    val content = formatted
    if (content == null) {
        SelectionContainer { Text(if (citations == null) text else text.replace(citationMarkers, "")) }
    } else {
        var target by remember { mutableStateOf<TextView?>(null) }
        if (citations != null) {
            val loader = LocalSiteIcons.current
            LaunchedEffect(content, loader, target) {
                val view = target ?: return@LaunchedEffect
                val displayed = view.text as? Spannable ?: return@LaunchedEffect
                val badges = displayed.getSpans(0, displayed.length, CitationBadge::class.java)
                for ((host, group) in badges.groupBy { it.host }) launch(Dispatchers.Main.immediate) {
                    val icon = loader.load(host) ?: return@launch
                    if (view.text !== displayed) return@launch
                    // A selectable TextView caches drawn paragraphs. Notify its span
                    // watcher so the cached line is redrawn without replacing the text.
                    group.forEach { badge ->
                        badge.icon = icon
                        displayed.setSpan(badge, displayed.getSpanStart(badge), displayed.getSpanEnd(badge),
                            displayed.getSpanFlags(badge))
                    }
                }
            }
        }
        AndroidView(factory = {
            TextView(it).apply {
                textSize = style.fontSize.value
                includeFontPadding = false
                setLineSpacing(0f, 1.16f)
                setTextIsSelectable(true)
                // Selectable text installs its own movement method, preventing Markwon
                // from installing the link handler for citations and normal links.
                movementMethod = object : LinkMovementMethod() {
                    override fun canSelectArbitrarily() = true
                }
            }
        }, update = {
            if (citations != null) target = it
            it.setTextColor(color)
            it.setLinkTextColor(linkColor)
            if (it.tag !== content) {
                renderer.setParsedMarkdown(it, content)
                it.tag = content
            }
        })
    }
}

@Composable
private fun Composer(room: Room, send: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) room.attach(it)
    }
    var options by remember { mutableStateOf(false) }
    val stop = if (room.ref.group) room.running && room.draft.isBlank() else room.busy
    val ready = room.loaded && !room.busy && !room.decoding && !room.loading && (room.draft.isNotBlank() || room.image != null)
    val custom = room.options != Options()
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).fillMaxWidth(),
        shape = RoundedCornerShape(27.dp),
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(Modifier.padding(5.dp)) {
            if (room.image != null || room.decoding) {
                Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    room.image?.let { Photo(it, 64) }
                    if (room.decoding) {
                        Text(stringResource(R.string.preparing), Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium)
                    } else {
                        Action(Icons.Rounded.Close, R.string.clear) { room.image = null }
                    }
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                if (!room.ref.group) {
                    IconButton(onClick = { picker.launch("image/*") }, enabled = !room.busy && !room.decoding) {
                        Icon(Icons.Rounded.Add, stringResource(R.string.attach),
                            Modifier.background(colors.surfaceContainer, CircleShape).padding(6.dp).size(21.dp))
                    }
                }
                BasicTextField(
                    value = room.draft, onValueChange = { room.draft = it }, modifier = Modifier.weight(1f),
                    readOnly = room.busy, maxLines = 6,
                    cursorBrush = SolidColor(colors.primary),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    decorationBox = { field ->
                        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .padding(start = if (room.ref.group) 14.dp else 6.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            contentAlignment = Alignment.CenterStart) {
                            val shortHint = room.ref.group || maxWidth < 155.dp * LocalDensity.current.fontScale
                            if (room.draft.isEmpty()) Text(
                                stringResource(if (shortHint) R.string.message else R.string.message_actovia),
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            field()
                        }
                    }
                )
                if (!room.ref.group) Box {
                    IconButton(onClick = { options = true }, enabled = !room.busy) {
                        Icon(ImageVector.vectorResource(R.drawable.ic_tune), stringResource(R.string.options),
                            Modifier.background(if (custom) colors.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                                CircleShape).padding(6.dp).size(20.dp))
                    }
                    DropdownMenu(options, { options = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.research)) }, onClick = {
                            room.options = room.options.copy(research = !room.options.research)
                        }, trailingIcon = { Checkbox(room.options.research, null) })
                        HorizontalDivider()
                        Text(stringResource(R.string.effort), Modifier.padding(16.dp),
                            style = MaterialTheme.typography.labelMedium)
                        listOf(null, "low", "medium", "high", "xhigh", "max").forEach { effort ->
                            DropdownMenuItem(
                                text = { Text(effort ?: stringResource(R.string.default_effort)) },
                                trailingIcon = { if (room.options.effort == effort) Icon(Icons.Rounded.Check, null) },
                                onClick = { room.options = room.options.copy(effort = effort); options = false }
                            )
                        }
                    }
                }
                FilledIconButton(
                    onClick = { if (stop) room.stop() else send() }, enabled = stop || ready,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (stop) colors.primary else colors.tertiary,
                        contentColor = if (stop) colors.onPrimary else colors.onTertiary,
                        disabledContainerColor = colors.surfaceContainer,
                        disabledContentColor = colors.outline
                    )
                ) {
                    Icon(ImageVector.vectorResource(if (stop) R.drawable.ic_stop else R.drawable.ic_arrow_upward),
                        stringResource(if (stop) R.string.stop else R.string.send), Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
private fun ApprovalCard(request: Approval, room: Room) {
    val expired by produceState(request.expires <= System.currentTimeMillis(), request) {
        delay((request.expires - System.currentTimeMillis()).coerceAtLeast(0))
        value = true
    }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(stringResource(R.string.approve_title, request.tool), fontWeight = FontWeight.Bold)
            Text(sanitize(request.summary), Modifier.heightIn(max = 175.dp).verticalScroll(rememberScrollState()),
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            if (request.truncated) Text(stringResource(R.string.truncated))
            if (expired) Text(stringResource(R.string.expired)) else Row {
                TextButton(onClick = { room.answer(request, false) }) { Text(stringResource(R.string.deny)) }
                Button(onClick = { room.answer(request, true) }, enabled = !request.truncated) {
                    Text(stringResource(R.string.allow))
                }
            }
        }
    }
}
