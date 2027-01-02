package app.yancey.actovia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.noties.markwon.Markwon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun richContent(text: String, streaming: Boolean): RichReply? {
    if (text.length <= 2048) return remember(text) { parseReply(text) }
    // Keep the previous token batch on screen until the new structure is ready.
    val result by produceState<Pair<String, RichReply>?>(null, text) {
        value = text to withContext(Dispatchers.Default) { parseReply(text) }
    }
    return result?.takeIf { streaming || it.first == text }?.second
}

@Composable
internal fun ReplyBody(
    reply: RichReply, renderer: Markwon, streaming: Boolean, run: String, respond: ((String) -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        reply.parts.forEach { part ->
            when (part) {
                is ReplyPart.Prose -> Markdown(part.text, renderer)
                is ReplyPart.Table -> ReplyTable(part, renderer)
                is ReplyPart.Code -> when {
                    !part.closed && streaming && part.language.startsWith("actovia-") -> LinearProgressIndicator()
                    part.language == "actovia-ui" || (part.closed && part.language.startsWith("actovia-")) ->
                        InteractivePart(part, renderer, run, respond)
                    else -> CodeBlock(part.language, part.text)
                }
            }
        }
    }
}

@Composable
internal fun Suggestions(items: List<FollowUp>, respond: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { item ->
            val request = if (item.schedule) stringResource(R.string.schedule_prompt, item.text) else item.text
            Surface(onClick = { respond(request) }, shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (item.schedule) Icon(Icons.Rounded.DateRange, null, Modifier.size(18.dp))
                    else Text("↖", color = MaterialTheme.colorScheme.secondary)
                    Text(item.text, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
internal fun CodeBlock(language: String, code: String) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            Row(Modifier.padding(start = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (isPlainCodeLanguage(language)) "" else displayCodeLanguage(language), Modifier.weight(1f), maxLines = 1,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ReplyActions(code, null, code = true)
            }
            SelectionContainer {
                Text(highlighted(language, code), Modifier.horizontalScroll(rememberScrollState()).padding(start = 15.dp, end = 15.dp, bottom = 14.dp),
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private val inline = Regex("""[`*_\[\\<]""")

@Composable
private fun ReplyTable(table: ReplyPart.Table, renderer: Markwon) {
    val colors = MaterialTheme.colorScheme
    var limit by remember { mutableIntStateOf(24) }
    val count = table.align.size
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f)), color = colors.surface) {
        BoxWithConstraints {
            val width = maxOf((maxWidth / count), (100 * fontScale).dp)
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                table.rows.take(limit).forEachIndexed { index, cells ->
                    if (index > 0) HorizontalDivider(Modifier.width(width * count),
                        color = colors.outlineVariant.copy(alpha = .45f))
                    Surface(color = if (index == 0) colors.surfaceContainer else colors.surface) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            cells.forEachIndexed { col, text ->
                                val alignment = when (table.align[col]) {
                                    AlignmentHint.Start -> Alignment.CenterStart
                                    AlignmentHint.Center -> Alignment.Center
                                    AlignmentHint.End -> Alignment.CenterEnd
                                }
                                Box(Modifier.width(width).padding(horizontal = 10.dp, vertical = 11.dp), alignment) {
                                    if (inline.containsMatchIn(text) || '【' in text) {
                                        Markdown(text.replace("<br>", "\n\n").replace("<br/>", "\n\n")
                                            .replace("<br />", "\n\n"), renderer, compact = true)
                                    } else SelectionContainer {
                                        Text(text, style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Normal)
                                    }
                                }
                            }
                        }
                    }
                }
                if (limit < table.rows.size) TextButton(onClick = { limit += 24 }) {
                    Text(stringResource(R.string.ui_more))
                }
            }
        }
    }
}
