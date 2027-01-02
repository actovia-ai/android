package app.yancey.actovia

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.noties.markwon.Markwon
import kotlinx.coroutines.*
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val citation = Regex("""\s*【[0-9,\s]+-source】""")

private fun ReplyPart.Code.readableBlock() = if (closed && language.startsWith("actovia-")) {
    parseInteractive(language.removePrefix("actovia-"), text)
} else null

internal fun RichReply.canSpeak() = parts.any { it !is ReplyPart.Code || it.readableBlock() != null }

internal fun speechText(text: String, plain: (String) -> String): String =
    parseReply(text).parts.mapNotNull { part ->
        when (part) {
            is ReplyPart.Prose -> plain(part.text)
            is ReplyPart.Table -> part.rows.joinToString("\n") { row -> plain(row.joinToString(", ")) }
            is ReplyPart.Code -> part.readableBlock()?.let { block ->
                (listOf(block.title) + block.steps + block.questions.map { it.text }).joinToString("\n")
            }
        }
    }.joinToString("\n\n").replace(citation, "").trim()

// The desktop's selected speech provider supplies the audio. Keep only the current
// response in memory, and never write chat text or recorded speech to shared storage.
private class SpeechData(private val bytes: ByteArray) : MediaDataSource() {
    override fun getSize() = bytes.size.toLong()
    override fun close() = Unit
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position !in 0 until getSize()) return -1
        val length = minOf(bytes.size - position.toInt(), size)
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + length)
        return length
    }
}

internal class ReadAloud(
    private val room: Room, private val renderer: Markwon, private val scope: CoroutineScope,
    private val context: Context,
) {
    var current by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var cached: Pair<String, ByteArray>? = null

    fun stop() {
        job?.cancel()
        job = null
        current = null
        loading = false
    }

    fun toggle(id: String, markdown: String) {
        val same = current == id
        stop()
        if (same) return
        if (room.error == context.getString(R.string.read_error)) room.error = null
        current = id
        loading = true
        job = scope.launch {
            try {
                val text = withContext(Dispatchers.Default) {
                    speechText(markdown) { renderer.toMarkdown(it).toString() }
                }
                if (text.isBlank()) throw IOException()
                val audio = cached?.takeIf { it.first == text }?.second ?: room.api.speech(text)
                if (audio.size <= 4 * 1024 * 1024) cached = text to audio
                play(audio)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                room.error = context.getString(R.string.read_error)
            } finally {
                if (current == id && isActive) {
                    current = null
                    loading = false
                }
            }
        }
    }

    private suspend fun play(audio: ByteArray) {
        val manager = context.getSystemService(AudioManager::class.java)
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener { if (it < 0) stop() }.build()
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(attributes)
            player.setDataSource(SpeechData(audio))
            suspendCancellableCoroutine { done ->
                player.setOnErrorListener { _, _, _ ->
                    if (done.isActive) done.resumeWithException(IOException())
                    true
                }
                player.setOnCompletionListener { if (done.isActive) done.resume(Unit) }
                player.setOnPreparedListener {
                    if (!done.isActive) return@setOnPreparedListener
                    if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                        done.resumeWithException(IOException())
                    } else {
                        loading = false
                        runCatching { it.start() }.onFailure { error -> done.resumeWithException(error) }
                    }
                }
                player.prepareAsync()
            }
        } finally {
            player.release()
            manager.abandonAudioFocusRequest(focus)
        }
    }
}

@Composable
internal fun rememberReadAloud(room: Room, renderer: Markwon): ReadAloud {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val reader = remember(room, renderer) { ReadAloud(room, renderer, scope, context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(reader, lifecycle) {
        val listener = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) reader.stop() }
        lifecycle.addObserver(listener)
        onDispose {
            lifecycle.removeObserver(listener)
            reader.stop()
        }
    }
    return reader
}

@Composable
internal fun SpeakButton(speech: ReadAloud, id: String, text: String, modifier: Modifier) {
    val active = speech.current == id
    val label = stringResource(if (active) R.string.read_stop else R.string.read_aloud)
    IconButton(modifier = modifier, onClick = { speech.toggle(id, text) }) {
        if (active && speech.loading) CircularProgressIndicator(
            Modifier.size(18.dp).semantics { contentDescription = label }, strokeWidth = 2.dp)
        else Icon(ImageVector.vectorResource(if (active) R.drawable.ic_stop else R.drawable.ic_speech),
            label, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
