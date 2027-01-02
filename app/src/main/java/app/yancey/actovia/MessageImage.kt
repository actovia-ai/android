package app.yancey.actovia

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.util.Base64

// Per paired session. Fetch only when composed, decode off the UI thread, and
// evict by decoded byte count rather than treating a poster like a thumbnail.
internal class PictureCache {
    private val slots = Semaphore(2)
    private val images = object : LruCache<String, Bitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun cached(key: String): Bitmap? = images[key]

    suspend fun get(key: String, load: suspend () -> ByteArray): Bitmap = slots.withPermit {
        cached(key) ?: withContext(Dispatchers.Default) {
            val bytes = load()
            ensureActive()
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            val side = maxOf(options.outWidth, options.outHeight)
            if (side !in 1..32768) throw IOException("Invalid image")
            options.inSampleSize = 1
            while (side / options.inSampleSize > 2048) options.inSampleSize *= 2
            options.inJustDecodeBounds = false
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw IOException("Invalid image")
            images.put(key, bitmap)
            bitmap
        }
    }
}

// One full-row request serves all photos of the visible message. Keep encoded
// data only while the row is composed and decode just the visible thumbnails.
internal class Attachments(private val line: Line) {
    private val lock = Mutex()
    private var full: List<String?>? = if (line.truncated) null else line.pictures

    suspend fun bytes(index: Int, fetch: suspend () -> Line): ByteArray {
        val pictures = lock.withLock {
            full ?: fetch().also {
                if (it.truncated || it.id != line.id || it.role != "user") throw IOException("Invalid message")
            }.pictures.also { full = it }
        }
        val data = pictures.getOrNull(index) ?: throw IOException("Missing attachment")
        return Base64.getDecoder().decode(data.substringAfter("base64,"))
    }
}

@Composable
internal fun AttachedImages(api: Transport, chat: String, line: Line) {
    val path = "chat/$chat/messages/${line.id}"
    val attachments = remember(api, path, line) { Attachments(line) }
    val multi = line.imageCount > 1
    val shape = RoundedCornerShape(14.dp)
    val container = Modifier.width(220.dp).padding(bottom = if (line.text.isBlank()) 0.dp else 8.dp)
    @Composable fun photo(index: Int, modifier: Modifier) {
        MessageImage(api, "$path#$index", 1f, modifier.clip(shape), R.string.attached) { client ->
            attachments.bytes(index) { client.userMessage(path) }
        }
    }
    if (!multi) photo(0, container)
    else {
        Text(stringResource(R.string.images, line.imageCount), Modifier.padding(bottom = 6.dp),
            style = MaterialTheme.typography.labelMedium)
        LazyRow(container, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(line.imageCount) { photo(it, Modifier.size(156.dp)) }
        }
    }
}

@Composable
internal fun MessageImage(
    api: Transport?, path: String?, ratio: Float, modifier: Modifier, label: Int,
    load: suspend (Transport) -> ByteArray,
) = key(api, path) {
    val description = stringResource(label)
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(path == null || api == null) }
    val bitmap by produceState(path?.let { api?.pictureCache?.cached(it) }, retry) {
        if (api == null || path == null || value != null) return@produceState
        failed = false
        try {
            value = api.pictureCache.get(path) { load(api) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is HttpFailure && e.status in listOf(400, 404, 410)) unavailable = true
            else failed = true
        }
    }
    val loaded = bitmap
    var preview by remember { mutableStateOf(false) }
    when {
        unavailable || failed -> Row(modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (failed) R.string.media_failed else R.string.media_unavailable),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            if (failed) TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
        }
        else -> {
            val actual = loaded?.let { it.width.toFloat() / it.height } ?: ratio
            Box(modifier.aspectRatio(actual.coerceIn(.5f, 3f)).background(MaterialTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center) {
                if (loaded == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else Image(loaded.asImageBitmap(), description, Modifier.fillMaxSize().clickable { preview = true })
            }
        }
    }
    if (preview && loaded != null) {
        Dialog({ preview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                var zoom by remember { mutableFloatStateOf(1f) }
                var pan by remember { mutableStateOf(Offset.Zero) }
                var size by remember { mutableStateOf(IntSize.Zero) }
                val transform = rememberTransformableState { scale, drag, _ ->
                    zoom = (zoom * scale).coerceIn(1f, 5f)
                    val x = size.width * (zoom - 1) / 2
                    val y = size.height * (zoom - 1) / 2
                    pan = Offset((pan.x + drag.x).coerceIn(-x, x), (pan.y + drag.y).coerceIn(-y, y))
                }
                Image(loaded.asImageBitmap(), description, Modifier.fillMaxSize().onSizeChanged { size = it }
                    .transformable(transform).graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    })
                IconButton({ preview = false }, Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.preview_close), tint = Color.White)
                }
            }
        }
    }
}
