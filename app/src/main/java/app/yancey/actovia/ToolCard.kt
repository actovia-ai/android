package app.yancey.actovia

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri

@Composable
internal fun ToolCard(name: String?, call: ToolCall?, result: ToolResult?, photo: String?, api: Transport?, chat: String?) {
    val colors = MaterialTheme.colorScheme
    val failed = result?.failed == true
    val artifact = result?.artifact
    var expanded by remember(result?.id, failed) { mutableStateOf(failed) }
    val title = when {
        artifact != null -> artifact.title ?: stringResource(R.string.tool_artifact)
        name == "deep_research" -> stringResource(R.string.research)
        name != null -> toolTitle(name)?.let { stringResource(it) } ?: name
        else -> stringResource(R.string.tool_output)
    }
    val subtitle = when {
        artifact != null -> stringResource(R.string.tool_artifact)
        failed -> stringResource(R.string.tool_failed)
        else -> result?.summary ?: call?.summary ?: if (result == null) stringResource(R.string.tool_pending) else null
    }
    val icon = when (name) {
        "web_search", "web_fetch", "browser_use", "grep", "find_files" -> Icons.Rounded.Search
        "terminal", "computer_use" -> ImageVector.vectorResource(R.drawable.ic_computer)
        "create_artifact" -> ImageVector.vectorResource(R.drawable.ic_package)
        "update_memory", "recall" -> ImageVector.vectorResource(R.drawable.ic_brain)
        "image_generation" -> ImageVector.vectorResource(R.drawable.ic_stars)
        else -> ImageVector.vectorResource(R.drawable.ic_tools)
    }
    val canExpand = !result?.output.isNullOrEmpty() || !result?.links.isNullOrEmpty() || call?.input != null
    val context = LocalContext.current
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f))) {
        Column {
            Row(Modifier.fillMaxWidth().then(if (canExpand && artifact == null) Modifier.clickable {
                expanded = !expanded
            } else Modifier).padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(20.dp), if (failed) colors.error else colors.secondary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (failed) colors.error else colors.onSurfaceVariant)
                }
                if (artifact != null) ArtifactButton(artifact, chat, api)
                else {
                    if (result != null && !failed) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), colors.secondary)
                    if (canExpand) Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        stringResource(if (expanded) R.string.tool_collapse else R.string.tool_expand), Modifier.size(20.dp))
                }
            }
            if (photo != null) Photo(photo, 312)
            if (expanded && canExpand && artifact == null) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .55f))
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    result?.links?.take(20)?.forEach { source ->
                        Column(Modifier.fillMaxWidth().clickable {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, source.link.toUri())) }
                        }.padding(vertical = 6.dp)) {
                            Text(source.title, color = colors.secondary, style = MaterialTheme.typography.titleSmall)
                            Text(source.host, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (call?.input != null && name != "terminal") ToolText(R.string.tool_input, call.input)
                    if (result != null && result.output.isNotBlank()) ToolText(R.string.tool_output, result.output)
                    if (name == "terminal" && result == null && call?.input != null) ToolText(R.string.tool_input, call.input)
                }
            }
        }
    }
}

@Composable
private fun ToolText(label: Int, value: String) {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SelectionContainer {
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}
