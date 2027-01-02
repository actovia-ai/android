package app.yancey.actovia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.noties.markwon.Markwon

@Composable
internal fun InteractivePart(part: ReplyPart.Code, renderer: Markwon, run: String, respond: ((String) -> Unit)?) {
    if (part.language == "actovia-ui") {
        if (part.closed && part.text.length in 1..65536) key(part) { MarkupCard(part) }
        else MarkupFallback(part)
        return
    }
    val block = remember(part) { parseInteractive(part.language.removePrefix("actovia-"), part.text) }
    if (block == null) {
        CodeBlock(part.language, part.text)
        return
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (block.title.isNotBlank()) Text(block.title, style = MaterialTheme.typography.titleMedium)
            block.details?.let { Markdown(it, renderer) }
            block.steps.forEachIndexed { i, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text((i + 1).toString(), color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.titleSmall)
                    Text(step, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (block.kind == "stock") {
                block.note?.let { Text(it) }
                val uri = LocalUriHandler.current
                TextButton(onClick = {
                    runCatching { uri.openUri("https://www.tradingview.com/symbols/${block.title.replace(':', '-')}/") }
                }) { Text(stringResource(R.string.ui_chart)) }
            }
            if (block.kind == "ask" || block.kind == "confirm") key(run, block) {
                Questionnaire(block, run, respond)
            }
        }
    }
}

@Composable
internal fun MarkupFallback(part: ReplyPart.Code) {
    var expanded by remember(part) { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Row(Modifier.padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ui_unavailable), Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                TextButton({ expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.ui_hide_code else R.string.ui_show_code))
                }
            }
            if (expanded) CodeBlock(part.language, part.text)
        }
    }
}

@Composable
private fun Questionnaire(block: Interactive, run: String, respond: ((String) -> Unit)?) {
    val enabled = respond != null
    val picks = remember { mutableStateMapOf<String, Set<Int>>() }
    val extras = remember { mutableStateMapOf<String, String>() }
    var note by remember { mutableStateOf("") }
    val other = stringResource(R.string.ui_other)
    val noteLabel = block.note ?: stringResource(R.string.ui_note)
    val yes = stringResource(R.string.ui_yes)
    val no = stringResource(R.string.ui_no)
    fun submit(decision: Boolean?) {
        val lines = mutableListOf<String>()
        if (decision != null) lines += "**${block.title}** " + if (decision) yes else no
        for (q in block.questions) {
            val selected = picks[q.id].orEmpty().sorted().map {
                q.options.getOrNull(it) ?: "$other: ${extras[q.id].orEmpty().trim()}"
            }
            lines += "**${q.text}** ${selected.joinToString(", ").ifEmpty { "—" }}"
        }
        if (note.isNotBlank()) lines += "**$noteLabel:** ${note.trim()}"
        respond?.invoke(block.answer(run, decision, lines))
    }
    for (q in block.questions) {
        val selected = picks[q.id].orEmpty()
        Text(q.text, style = MaterialTheme.typography.titleSmall)
        Column {
            val options = if (q.other) q.options + other else q.options
            options.forEachIndexed { index, option ->
                val checked = index in selected
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled) { on ->
                    picks[q.id] = when {
                        !on -> selected - index
                        q.multi -> selected + index
                        else -> setOf(index)
                    }
                }, verticalAlignment = Alignment.CenterVertically) {
                    if (q.multi) Checkbox(checked, null, enabled = enabled)
                    else RadioButton(checked, null, enabled = enabled)
                    Text(option, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (q.options.size in selected) OutlinedTextField(extras[q.id].orEmpty(),
                { extras[q.id] = it.replace(Regex("[\r\n]+"), " ").take(300) },
                singleLine = true, enabled = enabled, label = { Text(other) })
        }
    }
    if (!enabled) return
    OutlinedTextField(note, { note = it.replace(Regex("[\r\n]+"), " ").take(600) }, Modifier.fillMaxWidth(),
        label = { Text(noteLabel) }, singleLine = true)
    if (block.kind == "confirm") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ submit(false) }, Modifier.weight(1f)) { Text(block.reject ?: stringResource(R.string.ui_reject)) }
            Button({ submit(true) }, Modifier.weight(1f)) { Text(block.submit ?: stringResource(R.string.ui_approve)) }
        }
    } else {
        Button({ submit(null) }, Modifier.fillMaxWidth(), enabled = picks.values.any { it.isNotEmpty() } || note.isNotBlank()) {
            Text(block.submit ?: stringResource(R.string.ui_submit))
        }
    }
}
