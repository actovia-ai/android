package app.yancey.actovia

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withSave
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

private val domainLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
private val localSuffixes = listOf("local", "localhost", "internal", "lan", "home", "test", "invalid", "example", "arpa", "onion")

internal fun googleFavicon(host: String): HttpUrl? {
    val domain = host.lowercase().removeSuffix(".")
    val labels = domain.split('.')
    if (domain.length > 253 || labels.size < 2 || labels.any { !domainLabel.matches(it) } ||
        labels.last() in localSuffixes || labels.last().none { it in 'a'..'z' }) return null
    return HttpUrl.Builder().scheme("https").host("www.google.com").addPathSegments("s2/favicons")
        .addQueryParameter("domain", domain).addQueryParameter("sz", "64").build()
}

private val iconCdn = Regex("""t\d+\.gstatic\.com""")
// S2 hands off to this Google CDN. It can be reachable even on networks
// where www.google.com times out, so use the image endpoint first.
internal fun iconEndpoint(s2: HttpUrl): HttpUrl =
    HttpUrl.Builder().scheme("https").host("t2.gstatic.com").addPathSegment("faviconV2")
        .addQueryParameter("client", "SOCIAL").addQueryParameter("type", "FAVICON")
        .addQueryParameter("fallback_opts", "TYPE,SIZE,URL")
        .addQueryParameter("url", "https://" + requireNotNull(s2.queryParameter("domain")))
        .addQueryParameter("size", "64").build()

internal fun isIconRedirect(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        iconCdn.matches(url.host) && url.encodedPath == "/faviconV2"

// Separate from Transport. No desktop credentials, cookies, page paths or search terms.
// Google S2 normally redirects to a numbered gstatic image server.
private val iconClient by lazy {
    OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(5, TimeUnit.SECONDS).build()
}

private fun downloadIcon(url: HttpUrl, redirect: Boolean = true): Bitmap? {
    val request = Request.Builder().url(url).build()
    iconClient.newCall(request).execute().use { response ->
        if (redirect && response.isRedirect) {
            val target = response.header("Location")?.let(url::resolve) ?: return null
            if (!isIconRedirect(target)) return null
            response.close()
            return downloadIcon(target, redirect = false)
        }
        val body = response.body ?: return null
        if (!response.isSuccessful || body.contentType()?.type != "image") return null
        val input = body.source()
        if (input.request(128 * 1024L + 1)) return null
        val bytes = input.readByteArray()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..128 || bounds.outHeight !in 1..128) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}

// One small, memory-only cache shared by inline citations, the action bar and the sheet.
// Coalesce concurrent lookups and briefly remember failures while scrolling offline.
internal class SiteIcons(private val fetch: (HttpUrl) -> Bitmap? = { downloadIcon(it) }) {
    private class Entry(val bitmap: Bitmap?, val until: Long)
    private val entries = LinkedHashMap<String, Entry>(96, .75f, true)
    private val locks = Array(16) { Mutex() }
    private val io = Dispatchers.IO.limitedParallelism(4)

    private fun entry(host: String) = synchronized(entries) {
        entries[host]?.takeIf { it.until > SystemClock.elapsedRealtime() }
    }

    fun cached(host: String) = entry(host)?.bitmap

    suspend fun load(host: String): Bitmap? {
        entry(host)?.let { return it.bitmap }
        val url = googleFavicon(host) ?: return null
        return locks[host.hashCode() and 15].withLock {
            entry(host)?.let { return@withLock it.bitmap }
            val bitmap = withContext(io) {
                fun get(target: HttpUrl) = try { fetch(target) } catch (_: IOException) { null }
                get(iconEndpoint(url)) ?: get(url)
            }
            val ttl = if (bitmap == null) 60_000L else 3_600_000L
            synchronized(entries) {
                entries[host] = Entry(bitmap, SystemClock.elapsedRealtime() + ttl)
                if (entries.size > 96) entries.remove(entries.keys.first())
            }
            bitmap
        }
    }
}

private val sharedIcons = SiteIcons()
internal val LocalSiteIcons = staticCompositionLocalOf { sharedIcons }

// Always reserve the same square, including on a slow or unavailable connection.
internal fun Canvas.drawSiteIcon(bitmap: Bitmap?, x: Float, y: Float, side: Float, ink: Int, paint: Paint) {
    val r = side / 2
    val cx = x + r
    val cy = y + r
    if (bitmap != null) {
        paint.color = android.graphics.Color.WHITE
        drawCircle(cx, cy, r, paint)
        val scale = side / maxOf(bitmap.width, bitmap.height)
        withSave {
            translate(cx, cy)
            scale(scale, scale)
            drawBitmap(bitmap, -bitmap.width / 2f, -bitmap.height / 2f, paint)
        }
    } else {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = side * .078f
        paint.color = ink
        val radius = r * .76f
        drawCircle(cx, cy, radius, paint)
        drawOval(cx - radius * .44f, cy - radius, cx + radius * .44f, cy + radius, paint)
        drawLine(cx - radius, cy, cx + radius, cy, paint)
        paint.style = Paint.Style.FILL
    }
}

@Composable
internal fun SiteIcon(host: String, modifier: Modifier = Modifier) = key(host) {
    val loader = LocalSiteIcons.current
    val icon by produceState(loader.cached(host), loader) { value = loader.load(host) }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    } }
    val initial = remember(host) { host.removePrefix("www.").take(1).uppercase() }
    val colors = MaterialTheme.colorScheme
    val ink = colors.onSurfaceVariant.toArgb()
    Canvas(modifier.clip(CircleShape).background(colors.surfaceContainerHighest)
        .border(.5.dp, colors.outlineVariant.copy(alpha = .65f), CircleShape)) {
        val canvas = drawContext.canvas.nativeCanvas
        if (icon != null) canvas.drawSiteIcon(icon, 0f, 0f, size.minDimension, ink, paint)
        else {
            paint.color = ink
            paint.textSize = size.minDimension * .60f
            canvas.drawText(initial, center.x, center.y - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }
}
