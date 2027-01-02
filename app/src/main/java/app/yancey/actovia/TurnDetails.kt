package app.yancey.actovia

import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.delay

internal data class TurnPanel(val id: String, val sources: Boolean = false, val sourceNumber: Int? = null)

internal fun ChatTurnModel.liveSteps() = steps.isNotEmpty() && (!hasAnswer || pending != null)

@Composable
private fun summary(turn: ChatTurnModel, live: Boolean): String {
    val count = turn.steps.count { !it.isNote }
    val label = pluralStringResource(R.plurals.turn_steps, count, count)
    if (live) {
        val name = turn.pending?.name
        return if (name == null) stringResource(R.string.working)
        else (toolTitle(name)?.let { stringResource(it) } ?: name) + "…"
    }
    val details = when {
        turn.failed > 0 -> pluralStringResource(R.plurals.steps_failed, turn.failed, turn.failed)
        turn.pending != null -> stringResource(R.string.tool_unfinished)
        turn.durationMs != null -> DateUtils.formatElapsedTime(turn.durationMs.coerceAtLeast(1000) / 1000)
        else -> null
    }
    return if (details == null) label else "$label · $details"
}

@Composable
internal fun TimelineButton(turn: ChatTurnModel, live: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (turn.failed > 0 && !live) colors.error else colors.onSurfaceVariant
    Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = open)
        .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        when {
            live -> CircularProgressIndicator(Modifier.size(14.dp), color = colors.secondary, strokeWidth = 1.6.dp)
            turn.failed > 0 || turn.pending != null -> Icon(Icons.Rounded.Info, null, Modifier.size(16.dp), tint)
            else -> Icon(Icons.Rounded.Check, null, Modifier.size(17.dp), tint)
        }
        Text(summary(turn, live), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
            color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(17.dp), tint)
    }
}

@Composable
internal fun RowScope.SourceButton(sources: List<SourceLink>, open: () -> Unit) {
    val label = stringResource(R.string.turn_sources)
    val colors = MaterialTheme.colorScheme
    val hosts = remember(sources) { sources.distinctBy { it.host }.take(3) }
    Row(Modifier.weight(1f, fill = false).heightIn(min = 48.dp).clip(CircleShape)
        .clickable(role = Role.Button, onClick = open).semantics { contentDescription = label }
        .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width((20 + 14 * (hosts.size - 1)).dp).clearAndSetSemantics {}) {
            hosts.forEachIndexed { i, source ->
                SiteIcon(source.host, Modifier.offset(x = (14 * i).dp).size(20.dp)
                    .background(colors.surface, CircleShape).padding(1.dp))
            }
        }
        Text(label, Modifier.padding(start = 6.dp), color = colors.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun GeneratedTime(timestamp: Long) {
    val now by produceState(System.currentTimeMillis(), timestamp) {
        while (true) { delay(60_000); value = System.currentTimeMillis() }
    }
    val age = now - timestamp
    val text = when {
        age < 60_000 -> stringResource(R.string.time_now)
        age < DateUtils.HOUR_IN_MILLIS -> stringResource(R.string.time_minutes, age / 60_000)
        age < DateUtils.DAY_IN_MILLIS -> stringResource(R.string.time_hours, age / DateUtils.HOUR_IN_MILLIS)
        else -> DateUtils.formatDateTime(LocalContext.current, timestamp, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }
    Text(text, Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TurnDetails(
    turn: ChatTurnModel, panel: TurnPanel, active: Boolean, expand: (Line) -> Unit, close: () -> Unit,
) {
    val sources = panel.sources
    ModalBottomSheet(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (sources) stringResource(R.string.turn_sources) + " · " + turn.sources.size
                else summary(turn, active && turn.liveSteps()),
                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Action(Icons.Rounded.Close, R.string.preview_close, click = close)
        }
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp),
            state = rememberLazyListState(initialFirstVisibleItemIndex = (panel.sourceNumber ?: 1) - 1),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (sources) {
                itemsIndexed(turn.sources, key = { _, link -> link.link }) { i, link ->
                    SourceRow(link, i + 1, selected = panel.sourceNumber == i + 1)
                }
            } else {
                itemsIndexed(turn.steps) { _, step ->
                    val line = step.line
                    Column {
                        if (step.isNote) SelectionContainer {
                            Text(line.text, Modifier.padding(6.dp), style = MaterialTheme.typography.bodyMedium)
                        } else ToolCard(step.name, step.call, line.result, null, null, null, active)
                        if (line.truncated) TextButton({ expand(line) }) { Text(stringResource(R.string.full_message)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SourceRow(source: SourceLink, number: Int? = null, selected: Boolean = false) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .then(if (selected) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh) else Modifier)
        .clickable {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, source.link.toUri())) }
    }.padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        if (number != null) Text(number.toString(), style = MaterialTheme.typography.labelMedium)
        SiteIcon(source.host, Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(source.title, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.titleSmall)
            Text(source.host, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp))
    }
}
