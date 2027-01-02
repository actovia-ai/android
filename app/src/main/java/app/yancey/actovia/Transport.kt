package app.yancey.actovia

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.EventListener
import okhttp3.Dispatcher
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class HttpFailure(val status: Int, val code: String?, val detail: String?) : IOException()

// TLS shutdown may write a close alert. Cancellation callbacks can run on the UI thread
// and must still clean up sockets after their owning workspace has been cancelled.
private val socketCleanup = Dispatchers.IO.asExecutor()

// Record when OkHttp first starts writing a request. A pre-connect failure may try
// the next QR address. A POST whose delivery is ambiguous must never be replayed.
private class Exchange : EventListener() {
    @Volatile var started = false
    override fun requestHeadersStart(call: Call) { started = true }
}

private class DesktopTrust(pin: String) : X509TrustManager {
    private val expected = Base64.getUrlDecoder().decode(pin)
    fun matches(cert: X509Certificate): Boolean =
        MessageDigest.isEqual(expected, MessageDigest.getInstance("SHA-256").digest(cert.encoded))

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        if (chain.isEmpty() || !matches(chain[0])) throw CertificateException("Unexpected desktop certificate")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {
        throw CertificateException("Client certificates are not accepted")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

// One client and connection pool per pairing. The certificate DER from the QR, not a
// public CA or a fixed hostname, authenticates every LAN and Tailscale address.
internal class Transport(val computer: Computer) {
    @Volatile var lastHost = computer.hosts.first()
        private set
    private val trust = DesktopTrust(computer.pin)
    private val closed = AtomicBoolean()
    private val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    private val client = OkHttpClient.Builder()
        .sslSocketFactory(tls.socketFactory, trust)
        .hostnameVerifier { host, session ->
            computer.hosts.any { it.equals(host, ignoreCase = true) } &&
                trust.matches(session.peerCertificates.first() as X509Certificate)
        }
        .eventListenerFactory { it.request().tag(Exchange::class.java) ?: EventListener.NONE }
        .connectionPool(ConnectionPool(5, 4, TimeUnit.SECONDS))
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    // Stale pooled sockets may be recovered transparently only for reads.
    private val readClient = client.newBuilder().retryOnConnectionFailure(true).build()
    // Long-running replies must leave capacity for a tool decision or Stop.
    private val streamClient = client.newBuilder().dispatcher(Dispatcher())
        .readTimeout(1, TimeUnit.HOURS).build()
    // Groups send a heartbeat every 15 seconds. Reconnect if three are missed.
    private val groupClient = streamClient.newBuilder().readTimeout(50, TimeUnit.SECONDS).build()

    private val backupClient by lazy { client.newBuilder().readTimeout(300, TimeUnit.SECONDS).build() }
    private val speechClient by lazy { client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build() }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        socketCleanup.execute {
            client.dispatcher.cancelAll()
            streamClient.dispatcher.cancelAll()
            client.connectionPool.evictAll()
        }
    }

    suspend fun json(
        path: String, method: String = "GET", body: JSONObject? = null,
        query: Map<String, String?> = emptyMap(),
    ): Any = request(path, method, body, query, false) {
        JSONTokener(it.body!!.string()).nextValue()
    }

    suspend fun stream(path: String, body: JSONObject? = null, consume: (JSONObject) -> Unit) {
        request(path, if (body == null) "GET" else "POST", body, emptyMap(), true) {
            readEvents(it.body!!.charStream().buffered(), consume)
        }
    }

    suspend fun sandboxFile(path: String): ByteArray {
        require(path == sandboxPage || sandboxAsset.matches(path))
        return request("artifacts/sandbox/$path", "GET", null, emptyMap(), false) {
            val source = it.body!!.source()
            require(!source.request(4L * 1024 * 1024 + 1)) { "Oversized sandbox asset" }
            source.readByteArray()
        }
    }

    suspend fun speech(text: String): ByteArray =
        request("audio/speech", "POST", JSONObject().put("text", text), emptyMap(), false) {
            val source = it.body!!.source()
            if (source.request(16L * 1024 * 1024 + 1)) throw IOException("Speech response too large")
            source.readByteArray()
        }

    val pictureCache by lazy { PictureCache() }

    suspend fun userMessage(path: String): Line =
        request(path, "GET", null, emptyMap(), false) {
            val input = it.body!!.source()
            if (input.request(32L * 1024 * 1024 + 1)) throw IOException("Attachments too large")
            Line.parse(JSONObject(input.readUtf8()))
        }

    suspend fun generatedImage(image: GeneratedImage): ByteArray =
        request(requireNotNull(image.path()), "GET", null, emptyMap(), false) {
            val body = it.body ?: throw IOException("No image")
            if (body.contentType()?.type != "image") throw IOException("Unexpected media type")
            val input = body.source()
            if (input.request(20L * 1024 * 1024 + 1)) throw IOException("Image too large")
            input.readByteArray()
        }

    private suspend fun <T> request(
        path: String, method: String, body: JSONObject?, query: Map<String, String?>,
        streaming: Boolean, consume: (Response) -> T,
    ): T {
        val pairing = computer.token == null
        require(!pairing || (path == "pair" && method == "POST"))
        val sender = when {
            path == "backup/now" -> backupClient
            path == "audio/speech" -> speechClient
            !streaming && method == "GET" -> readClient
            !streaming -> client
            method == "GET" -> groupClient
            else -> streamClient
        }
        val content = body?.toString()?.toRequestBody("application/json".toMediaType())
        val preferred = lastHost
        var unlocked = false
        var failure: IOException? = null
        for (host in listOf(preferred) + (computer.hosts - preferred)) {
            val url = HttpUrl.Builder().scheme("https").host(host).port(computer.port)
                .addPathSegments("api/v1")
            path.split('/').forEach { require(it !in setOf(".", "..", "")); url.addPathSegment(it) }
            query.forEach { (k, v) -> if (v != null) url.addQueryParameter(k, v) }
            val exchange = Exchange()
            val request = Request.Builder().url(url.build()).tag(Exchange::class.java, exchange).apply {
                header("X-Actovia-Platform", "android")
                computer.token?.let { header("Authorization", "Bearer $it") }
                if (streaming) header("Accept", "text/event-stream")
            }.method(method, content).build()

            while (true) {
                if (closed.get()) throw IOException("Connection closed")
                try {
                    val call = sender.newCall(request)
                    return call.read { response ->
                        lastHost = host
                        if (!response.isSuccessful) {
                            val error = runCatching {
                                JSONObject(response.peekBody(8192).string()).optJSONObject("error")
                            }.getOrNull()
                            throw HttpFailure(response.code, error?.string("code"), error?.string("message"))
                        }
                        consume(response)
                    }
                } catch (error: HttpFailure) {
                    if (pairing || unlocked || path == "lock/unlock" ||
                        error.status != 423 || error.code != "APP_LOCKED") throw error
                    unlocked = true
                    json("lock/unlock", "POST", JSONObject())
                } catch (error: IOException) {
                    if (exchange.started) throw error
                    failure = error
                    break
                }
            }
        }
        throw failure ?: IOException()
    }
}

// Keep the cancellation handler alive until EOF. Stop must close the socket even
// during a long silent inference. JSON parsing runs on the OkHttp dispatcher.
private suspend fun <T> Call.read(block: (Response) -> T): T = suspendCancellableCoroutine { result ->
    result.invokeOnCancellation { socketCleanup.execute { cancel() } }
    if (!result.isActive) return@suspendCancellableCoroutine
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            result.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                result.resume(response.use(block))
            } catch (e: Exception) {
                result.resumeWithException(e)
            }
        }
    })
}
