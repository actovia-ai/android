package app.yancey.actovia

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ClickableSpan
import android.text.style.ReplacementSpan
import android.view.View
import androidx.compose.runtime.compositionLocalOf
import kotlin.math.ceil

internal val citationMarkers = Regex("""【([0-9,\s]+)-source】""")
internal fun MatchResult.ranks() = groupValues[1].splitToSequence(',').mapNotNull { it.trim().toIntOrNull() }

// The page contains the whole chat's source index. Loaded runs contribute their own
// results in chronological order, so a later answer can never supply an earlier citation.
internal fun priorSources(sources: List<Pair<String, SourceLink>>, rows: List<Line>): List<SourceLink> {
    if (sources.isEmpty()) return emptyList()
    val loaded = rows.mapTo(hashSetOf()) { it.run }
    return sources.mapNotNull { (run, link) -> link.takeUnless { run in loaded } }
}

private fun MatchResult.numbers(references: Map<Int, Int>) = ranks().mapNotNull(references::get).distinct()

internal fun ChatTurnModel.copyAnswer(markdown: String, heading: String): String {
    if ('【' !in markdown) return markdown
    val used = sortedSetOf<Int>()
    val body = citationMarkers.replace(markdown) { match ->
        match.numbers(references).joinToString("") { number ->
            used += number
            "[$number]"
        }
    }
    if (used.isEmpty()) return body
    return buildString {
        append(body.trimEnd()).append("\n\n---\n\n## ").append(heading).append('\n')
        for (number in used) {
            val source = sources[number - 1]
            append("\n- [$number] ").append(source.title.replace('\n', ' ').replace('\r', ' '))
            if (source.title != source.host) append(" (${source.host})")
            append(' ').append(source.link)
        }
    }
}

internal class Citations(val references: Map<Int, Int>, val sources: List<SourceLink>, val show: (Int) -> Unit)
internal val LocalCitations = compositionLocalOf<Citations?> { null }

internal data class BadgeStyle(val em: Float, val width: Int, val fill: Int, val ink: Int, val muted: Int)

// A ReplacementSpan keeps the icon, site name and +N on one line. Measure only once,
// and keep that width when the site's icon arrives.
internal class CitationBadge(
    val host: String, label: String, extra: Int, private val style: BadgeStyle,
) : ReplacementSpan() {
    var icon: Bitmap? = null
    private val em = style.em
    private val brush = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        textSize = em * .71f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val suffix = if (extra > 0) " +$extra" else ""
    private val iconSide = em * .80f
    private val suffixWidth = brush.measureText(suffix)
    private val padding = em * .38f
    private val gap = em * .26f
    private val base = 2 * padding + iconSide + gap + suffixWidth + em * .32f
    private val name = TextUtils.ellipsize(label, brush,
        (minOf(style.width.toFloat(), 12.5f * em) - base).coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()
    private val width = ceil(base + brush.measureText(name)).toInt()
    val caption = name + suffix

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) paint.getFontMetricsInt(fm)
        return width
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float,
        top: Int, y: Int, bottom: Int, paint: Paint) {
        val center = y - .35f * em
        val r = em * .60f
        val left = x + em * .16f
        val right = x + width - em * .16f
        brush.color = style.fill
        canvas.drawRoundRect(left, center - r, right, center + r, r, r, brush)
        canvas.drawSiteIcon(icon, left + padding, center - iconSide / 2, iconSide, style.muted, brush)
        val baseline = center - (brush.ascent() + brush.descent()) * .5f
        brush.color = style.ink
        canvas.drawText(name, left + padding + iconSide + gap, baseline, brush)
        if (suffix.isNotEmpty()) {
            brush.color = style.muted
            canvas.drawText(suffix, right - padding - suffixWidth, baseline, brush)
        }
    }
}

private val citationGroup = Regex("""【[0-9,\s]+-source】(?:[ \t]*【[0-9,\s]+-source】)*""")

// Attach spans after Markwon has parsed the text. URLs stay out of the Markdown
// and tapping a group opens the source list at the first cited page.
internal fun citationSpans(content: Spanned, citations: Citations, style: BadgeStyle): Spanned {
    if ('【' !in content) return content
    val result = SpannableStringBuilder(content)
    for (match in citationGroup.findAll(content).toList().asReversed()) {
        val numbers = citationMarkers.findAll(match.value)
            .flatMap { it.numbers(citations.references) }.distinct().toList()
        val number = numbers.firstOrNull()
        val replacement = SpannableStringBuilder()
        if (number != null) {
            val source = citations.sources[number - 1]
            val badge = CitationBadge(source.host, source.badgeLabel, numbers.size - 1, style)
            replacement.append(badge.caption.ifBlank { source.host })
            replacement.setSpan(badge, 0, replacement.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            replacement.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) = citations.show(number)
                override fun updateDrawState(ds: TextPaint) { ds.isUnderlineText = false }
            }, 0, replacement.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        result.replace(match.range.first, match.range.last + 1, replacement)
    }
    return result
}
