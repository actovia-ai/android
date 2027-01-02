package app.yancey.actovia

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.util.Base64
import android.view.View
import android.webkit.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

internal const val sandboxPage = "src/renderer/sub-apps/artifacts/index.html"
internal val sandboxAsset = Regex("""assets/[A-Za-z0-9_-][A-Za-z0-9_.-]{0,180}\.(?:css|m?js)""")
private val reference = Regex("""(?:src|href)=["'](?:\.\./|/|\./)*(assets/[^"']+)["']""")
private val idPattern = Regex("[a-zA-Z0-9_-]{1,128}")
internal fun sandboxDependencies(html: String): Set<String> {
    val paths = reference.findAll(html).map { it.groupValues[1] }.toSet()
    require(paths.size in 1..96 && paths.all { sandboxAsset.matches(it) })
    return paths
}

internal fun artifactPath(chat: String, id: String): String {
    require(idPattern.matches(chat) && chat != "sandbox" && idPattern.matches(id))
    return "artifacts/$chat/$id"
}

// Load the desktop build before starting a WebView. No request made by an artifact, even to
// its own origin, can initiate a request to the paired computer or see the bearer token.
private suspend fun Transport.sandbox(): Map<String, ByteArray> = coroutineScope {
    val html = sandboxFile(sandboxPage).decodeToString()
    val paths = sandboxDependencies(html)
    val bytes = AtomicLong()
    val files = paths.map { path ->
        async {
            val data = sandboxFile(path)
            require(bytes.addAndGet(data.size.toLong()) <= 16 * 1024 * 1024)
            path to data
        }
    }.awaitAll().toMap()
    files + mapOf(
        sandboxPage to html.replaceFirst("<head>", """<head><script src="/ready.js"></script>""").encodeToByteArray(),
        "ready.js" to """
            window.addEventListener('message', e => {
              if (e.source !== window) return;
              if (e.data?.type === 'artifact-sandbox-ready') window.ready = true;
              if (e.data?.type === 'artifact-sandbox-rendered') window.rendered = true;
              if (e.data?.type === 'artifact-sandbox-error') window.failed = true;
            });
        """.trimIndent().encodeToByteArray()
    )
}

@Composable
internal fun ArtifactButton(artifact: Artifact, chat: String?, api: Transport?) {
    var opened by remember(artifact.id) { mutableStateOf(false) }
    FilledTonalButton({ opened = true }) { Text(stringResource(R.string.preview)) }
    if (!opened) return
    Dialog({ opened = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                var source by remember { mutableStateOf(false) }
                var failed by remember { mutableStateOf(false) }
                val code by produceState(artifact.code, artifact, api, chat) {
                    if (artifact.code == null) {
                        value = runCatching {
                            val path = artifactPath(requireNotNull(artifact.chat ?: chat), artifact.id)
                            (requireNotNull(api).json(path) as JSONObject).string("code")
                        }.getOrNull()
                        failed = value == null
                    }
                }
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(artifact.title ?: stringResource(R.string.tool_artifact), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton({ source = !source }) { Text(stringResource(if (source) R.string.preview else R.string.code_label)) }
                    Action(Icons.Rounded.Close, R.string.preview_close) { opened = false }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when {
                        failed -> Text(stringResource(R.string.code_failed), Modifier.padding(24.dp))
                        code == null -> CircularProgressIndicator()
                        source -> Column(Modifier.align(Alignment.TopStart).verticalScroll(rememberScrollState()).padding(12.dp)) {
                            CodeBlock("JSX", code.orEmpty())
                        }
                        else -> ArtifactPage(api, artifact.id, code.orEmpty())
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtifactPage(api: Transport?, id: String, code: String) {
    var error by remember { mutableStateOf(false) }
    val resources by produceState<Map<String, ByteArray>?>(null, api) {
        value = runCatching { withTimeout(30000) { requireNotNull(api).sandbox() } }.getOrNull()
        error = value == null
    }
    val files = resources
    val theme = if (isSystemInDarkTheme()) "dark" else "light"
    val message = remember(id, code, theme) {
        val data = JSONObject().put("type", "render").put("code", code).put("artifactId", id)
        """
        (() => {
          const start = () => {
            if (!window.ready) return setTimeout(start, 25);
            window.postMessage({type:'theme',theme:'$theme'}, location.origin);
            window.postMessage({type:'layout',layout:'page'}, location.origin);
            window.postMessage(JSON.parse(${JSONObject.quote(data.toString())}), location.origin);
          };
          start();
        })()
        """.trimIndent()
    }
    when {
        error -> Text(stringResource(R.string.preview_failed), Modifier.padding(24.dp))
        files == null -> CircularProgressIndicator()
        else -> OfflinePage(sandboxPage, files, message, Modifier.fillMaxSize(), { error = true })
    }
}

@Composable
internal fun MarkupCard(part: ReplyPart.Code) {
    val assets = LocalContext.current.assets
    val files by produceState<Map<String, ByteArray>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            listOf("ui.html", "compiler.js", "view.js").associateWith { assets.open(it).use { stream -> stream.readBytes() } }
        }
    }
    val icons by produceState<String?>(null, assets, part.text) {
        value = withContext(Dispatchers.IO) {
            // An unavailable glyph should never prevent reading the rest of the document.
            runCatching { MarkupIcons.forMarkup(assets, part.text) }.getOrDefault("{}")
        }
    }
    var failed by remember(part) { mutableStateOf(false) }
    var height by remember(part) { mutableIntStateOf(120) }
    val theme = if (isSystemInDarkTheme()) "dark" else "light"
    if (failed) {
        MarkupFallback(part)
        return
    }
    val page = files ?: return
    val shapes = icons ?: return
    val citations = LocalCitations.current
    val badges = remember(part.text, citations) {
        val data = JSONObject()
        if (citations != null) {
            for (rank in citationMarkers.findAll(part.text).flatMap { it.ranks() }.distinct()) {
                val number = citations.references[rank] ?: continue
                val source = citations.sources[number - 1]
                data.put(rank.toString(), JSONObject().put("number", number).put("label", source.badgeLabel))
            }
        }
        data.toString()
    }
    val script = remember(part.text, theme, shapes, badges) {
        "renderUI(${JSONObject.quote(part.text)}, '$theme', JSON.parse(${JSONObject.quote(shapes)}), " +
            "JSON.parse(${JSONObject.quote(badges)}))"
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        OfflinePage("ui.html", page, script,
            Modifier.fillMaxWidth().height(height.dp), { failed = true }) {
            height = it.coerceIn(64, 3200)
        }
    }
}

// Both documents have private synthetic origins, no JavaScript interface, no persistent
// storage, no external navigation and a closed, read-only map of resources.
@Composable
private fun OfflinePage(
    page: String, files: Map<String, ByteArray>, script: String, modifier: Modifier,
    failure: () -> Unit, size: ((Int) -> Unit)? = null,
) {
    if (remember { WebView.getCurrentWebViewPackage() } == null) {
        LaunchedEffect(Unit) { failure() }
    } else key(page, script) {
        BrowserContent(page, files, script, modifier, failure, size)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserContent(
    page: String, files: Map<String, ByteArray>, script: String, modifier: Modifier,
    failure: () -> Unit, size: ((Int) -> Unit)?,
) {
    val artifact = page == sandboxPage
    val citations = if (artifact) null else LocalCitations.current
    val icons = LocalSiteIcons.current
    val origin = if (artifact) "https://artifact.invalid/" else "https://ui.invalid/"
    var loaded by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<WebView?>(null) }
    // AndroidView normally delivers moves after the drawer has already claimed a
    // horizontal swipe. Decide on the initial pass, leaving vertical drags to the list.
    val touch = if (artifact) modifier else modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val parent = view?.parent ?: return@awaitEachGesture
            while (true) {
                val point = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                if (point == null || !point.pressed) break
                val delta = point.position - down.position
                if (delta.getDistance() < viewConfiguration.touchSlop) continue
                if (abs(delta.x) > abs(delta.y)) parent.requestDisallowInterceptTouchEvent(true)
                break
            }
        }
    }
    AndroidView(modifier = touch, factory = { context ->
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            // The bundled UI reports layout changes and compile failures via its document title.
            // Never attach a chrome client to the model's artifact.
            if (!artifact && size != null) webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(web: WebView, title: String?) {
                    if (title == "error=interactive-ui") {
                        failure()
                        return
                    }
                    title?.removePrefix("height=")?.toIntOrNull()?.takeIf { it > 0 }?.let(size)
                }
            }
            settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                domStorageEnabled = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                javaScriptCanOpenWindowsAutomatically = false
                javaScriptEnabled = true
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    val number = url.removePrefix(origin + "source/").toIntOrNull()
                    if (citations != null && request.isForMainFrame && request.hasGesture() &&
                        number != null && number in citations.references.values) citations.show(number)
                    return true
                }
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val url = request.url.toString()
                    val path = url.removePrefix(origin)
                    val bytes = if (url.startsWith(origin) && request.method == "GET") files[path] else null
                    if (bytes == null) return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), null)
                    val mime = when (path.substringAfterLast('.')) {
                        "html" -> "text/html"
                        "css" -> "text/css"
                        else -> "text/javascript"
                    }
                    val eval = if (artifact) "'unsafe-eval'" else ""
                    val csp = "default-src 'none'; script-src 'self' $eval; style-src 'self' 'unsafe-inline'; " +
                        "img-src data: blob:; font-src data:; base-uri 'none'; form-action 'none'; frame-src 'none'"
                    return WebResourceResponse(mime, "utf-8", 200, "OK",
                        mapOf("Content-Security-Policy" to csp, "Cache-Control" to "no-store"), bytes.inputStream())
                }
                override fun onPageFinished(web: WebView, url: String) {
                    if (url == origin + page && !loaded) {
                        web.evaluateJavascript(script, null)
                        loaded = true
                    }
                }
                override fun onRenderProcessGone(web: WebView, detail: RenderProcessGoneDetail): Boolean {
                    failure()
                    return true
                }
            }
            view = this
            loadUrl(origin + page)
        }
    }, onRelease = { it.destroy() })
    LaunchedEffect(loaded, icons, citations) {
        if (!loaded || citations == null) return@LaunchedEffect
        val pageView = view ?: return@LaunchedEffect
        // Only the local card renderer can ask for numbered icons. No network or
        // bridge is exposed to the document, and late icons preserve slider state.
        val ids = suspendCancellableCoroutine<String> { result ->
            pageView.evaluateJavascript("window.cardSources?.() || []") { result.resumeWith(Result.success(it)) }
        }
        val numbers = runCatching { org.json.JSONArray(ids) }.getOrNull() ?: return@LaunchedEffect
        for (i in 0 until numbers.length()) {
            val number = numbers.optInt(i)
            val source = citations.sources.getOrNull(number - 1) ?: continue
            launch(Dispatchers.Main.immediate) {
                val bitmap = icons.load(source.host) ?: return@launch
                val data = withContext(Dispatchers.Default) {
                    val bytes = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
                    Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                }
                pageView.evaluateJavascript("window.setCardIcon($number, '$data')", null)
            }
        }
    }
    LaunchedEffect(loaded) {
        if (loaded) {
            var status = 0
            for (attempt in 1..100) {
                val check = if (artifact) "window.failed ? -1 : (window.rendered ? 1 : 0)"
                    else "window.rendered ? document.body.offsetHeight : -1"
                view?.evaluateJavascript(check) { status = it.toIntOrNull() ?: -1 }
                delay(80)
                if (status < 0) break
                if (status > 0) {
                    size?.invoke(status)
                    return@LaunchedEffect
                }
            }
        } else delay(10000)
        failure()
    }
}
