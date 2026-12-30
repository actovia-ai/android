package app.yancey.actovia

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import java.text.DateFormat
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

private fun Long.formatted(): String = NumberFormat.getIntegerInstance().format(this)

@Composable
internal fun ProfilePage(state: SettingsState) {
    val usage = state.usage ?: return
    val stats = state.stats ?: return
    var cumulative by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableIntStateOf(29) }
    val colors = MaterialTheme.colorScheme
    GroupTitle(R.string.usage_stats_lifetimetokens)
    SettingsGroup {
        Text(usage.optLong("totalTokens").formatted(), Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        SettingValue(R.string.usage_stats_peakday, stats.peak.formatted())
        SettingValue(R.string.usage_stats_currentstreak, pluralStringResource(R.plurals.usage_days, stats.streak, stats.streak))
        SettingValue(R.string.usage_stats_longeststreak, pluralStringResource(R.plurals.usage_days, stats.longest, stats.longest))
    }
    GroupTitle(R.string.usage_activity_heading)
    SettingsGroup {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(!cumulative, { cumulative = false }, label = { Text(stringResource(R.string.usage_activity_mode_daily)) })
            FilterChip(cumulative, { cumulative = true }, label = { Text(stringResource(R.string.usage_activity_mode_cumulative)) })
        }
        val series = remember(stats, cumulative) {
            if (cumulative) stats.daily.runningFold(0L, Long::plus).drop(1) else stats.daily
        }
        val max = series.maxOrNull()?.coerceAtLeast(1) ?: 1
        val date = stats.today.minusDays(29L - day)
        val label = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        val reading = stringResource(R.string.usage_graph, label, series[day].formatted())
        Text(reading, Modifier.padding(16.dp),
            style = MaterialTheme.typography.titleSmall)
        fun selectDay(x: Float, width: Int) {
            day = (x * series.size / width).toInt().coerceIn(series.indices)
        }
        Row(Modifier.fillMaxWidth().height(116.dp).padding(horizontal = 14.dp)
            .semantics {
                stateDescription = reading
                progressBarRangeInfo = ProgressBarRangeInfo(day.toFloat(), 0f..29f, 28)
                setProgress {
                    day = kotlin.math.round(it).toInt().coerceIn(series.indices)
                    true
                }
            }
            .pointerInput(Unit) { detectTapGestures { selectDay(it.x, size.width) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> selectDay(change.position.x, size.width) } },
            verticalAlignment = Alignment.Bottom) {
            series.forEachIndexed { i, value ->
                val selected = i == day
                Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 1.dp)
                    .background(if (selected) colors.primaryContainer else colors.surfaceContainerLowest, RoundedCornerShape(3.dp)),
                    contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.fillMaxWidth().height((112f * value / max).coerceIn(3f,112f).dp)
                        .background(if (selected) colors.primary else colors.primary.copy(alpha = .38f), RoundedCornerShape(3.dp)))
                }
            }
        }
        val short = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween) {
            val style = MaterialTheme.typography.labelMedium
            Text(stats.today.minusDays(29).format(short), style = style, color = colors.onSurfaceVariant)
            Text(stringResource(R.string.usage_window), style = style, color = colors.onSurfaceVariant)
            Text(stats.today.format(short), style = style, color = colors.onSurfaceVariant)
        }
    }
    GroupTitle(R.string.usage_topmodels_sectiontitle)
    SettingsGroup {
        if (stats.top.isEmpty()) Hint(R.string.usage_topmodels_empty)
        stats.top.forEach { model ->
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                SettingText(model.optString("model"), model.string("provider"))
                Text(model.tokens().formatted())
            }
        }
    }
    GroupTitle(R.string.usage_insights_sectiontitle)
    SettingsGroup {
        state.chats?.let { SettingValue(R.string.usage_insights_totalchats, it.toLong().formatted()) }
        SettingValue(R.string.usage_insights_modelrequests, usage.optLong("totalRequests").formatted())
        state.skills?.let { skills ->
            SettingValue(R.string.skills, skills.size.toString())
            SettingValue(R.string.usage_insights_activeskills, skills.count { it.optBoolean("isActive") }.toString())
        }
    }
}

private fun dateLabel(raw: String): String = runCatching {
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date.from(Instant.parse(raw)))
}.getOrDefault(raw)

@Composable
internal fun BackupPage(state: SettingsState) {
    val status = state.backup ?: return
    val context = LocalContext.current
    Hint(R.string.backup_oncomputer)
    SettingsGroup {
        SettingValue(R.string.backup_autobackup_label,
            stringResource(if (status.optBoolean("autoBackup", true)) R.string.on_label else R.string.off_label))
        SettingValue(R.string.backup_lastbackup_label, status.string("lastBackupAt")?.let(::dateLabel)
            ?: stringResource(R.string.backup_lastbackup_none))
        val busy = state.work.backingUp
        Button(onClick = state::backupNow, enabled = !busy && !state.saving && !state.loading,
            modifier = Modifier.padding(12.dp).fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(if (busy) R.string.backup_busy else R.string.backup_backupnow_button))
        }
    }
    GroupTitle(R.string.backup_recentbackups_label)
    SettingsGroup {
        SettingValue(R.string.backup_count, state.copies.size.toString())
        state.copies.take(5).forEach { item ->
            HorizontalDivider(Modifier.padding(start = 14.dp))
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                SettingText(dateLabel(item.optString("createdAt")), item.string("name"))
                Text(android.text.format.Formatter.formatFileSize(context, item.optLong("size")),
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
