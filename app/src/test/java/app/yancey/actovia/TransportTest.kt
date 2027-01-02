package app.yancey.actovia

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class TransportTest {
    private val server = MockWebServer()
    private val certificate = HeldCertificate.Builder().commonName("Actovia").build()
    private val pin = Base64.getUrlEncoder().withoutPadding().encodeToString(
        MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded)
    )
    private lateinit var transport: Transport

    @Before fun start() {
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(tls.sslSocketFactory(), false)
        server.start()
        transport = Transport(Computer(listOf("127.0.0.1"), server.port, pin, "Studio", "mobile"))
    }

    @After fun stop() {
        transport.close()
        server.shutdown()
    }

    @Test fun pairingWithoutBearerThenAuthorizedSearch() = runBlocking {
        val pair = Transport(Computer(listOf("127.0.0.1"), server.port, pin, "Studio"))
        server.enqueue(MockResponse().setBody("""{"token":"new","deviceId":"phone"}"""))
        try {
            pair.json("pair", "POST", JSONObject().put("code", "once"))
            val request = server.takeRequest()
            assertEquals("/api/v1/pair", request.path)
            assertNull(request.getHeader("Authorization"))
            assertEquals("once", JSONObject(request.body.readUtf8()).getString("code"))
        } finally {
            pair.close()
        }
        server.enqueue(MockResponse().setBody("[]"))
        transport.json("chat/search", query = mapOf("query" to "a + & 你好"))
        val search = server.takeRequest()
        assertEquals("Bearer mobile", search.getHeader("Authorization"))
        assertEquals("a + & 你好", search.requestUrl?.queryParameter("query"))
    }

    @Test fun wrongCertificateFailsBeforeAnyHttpRequest() = runBlocking {
        val other = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32))
        val mismatched = Transport(Computer(listOf("127.0.0.1"), server.port, other, "Studio", "mobile"))
        server.enqueue(MockResponse().setBody("{}"))
        try {
            val error = runCatching { mismatched.json("pair") }.exceptionOrNull()
            assertTrue(error is SSLException)
            assertEquals(0, server.requestCount)
        } finally {
            mismatched.close()
        }
    }

    @Test fun truncatedPhotosShareOneRequestAndKeepTheirOriginalOrder() = runBlocking {
        val row = JSONObject("""{"id":"msg","role":"user","content":[
            {"type":"image","data":"Zmlyc3Q="},
            {"type":"text","text":"两张图"},
            {"type":"image","data":"data:image/png;base64,c2Vjb25k"}
        ]}""")
        server.enqueue(MockResponse().setBody(row.toString()))
        val page = Line.parse(row.put("truncated", true))
        assertEquals(listOf(null, null), page.pictures)
        assertFalse(page.needsExpansion)
        assertTrue(page.copy(text = "截断的长文本…").needsExpansion)
        val images = Attachments(page)
        val pictures = List(2) { index -> async {
            images.bytes(index) { transport.userMessage("chat/chat-1/messages/msg") }.decodeToString()
        } }
        assertEquals(listOf("first", "second"), pictures.map { it.await() })
        assertEquals(1, server.requestCount)
        assertEquals("/api/v1/chat/chat-1/messages/msg", server.takeRequest().path)
        val live = Attachments(Line.parse(row.put("truncated", false)))
        assertEquals("second", live.bytes(1) { error("already complete") }.decodeToString())
    }

    @Test fun generatedImageUsesThePairedSessionAndRejectsOtherResponses() = runBlocking {
        val image = GeneratedImage("chat-1", "frame-1.png", 1f)
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody("image data"))
        assertEquals("image data", transport.generatedImage(image).decodeToString())
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/media/chat-1/frame-1.png", request.path)
        assertEquals("Bearer mobile", request.getHeader("Authorization"))
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("not an image"))
        assertTrue(runCatching { transport.generatedImage(image) }.exceptionOrNull() is java.io.IOException)
        assertTrue(runCatching { transport.generatedImage(image.copy(chat = "../")) }.isFailure)
        assertEquals(2, server.requestCount)
    }

    @Test fun speechPostsOnlyTheRequestedTextToThePairedDesktop() = runBlocking {
        server.enqueue(MockResponse().setBody("audio"))
        assertEquals("audio", transport.speech("你好").decodeToString())
        val request = server.takeRequest()
        assertEquals("/api/v1/audio/speech", request.path)
        assertEquals("POST", request.method)
        assertEquals("Bearer mobile", request.getHeader("Authorization"))
        assertEquals("""{"text":"你好"}""", request.body.readUtf8())
    }

    @Test fun neverFollowsRedirectsOrRetriesRevocation() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/unexpected")))
        server.enqueue(MockResponse().setResponseCode(401))
        for (status in listOf(302, 401)) {
            val error = runCatching { transport.json("history") }.exceptionOrNull()
            assertEquals(status, (error as HttpFailure).status)
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun lostReplyDoesNotReplayAPostOnAnotherAddress() = runBlocking {
        val multi = Transport(Computer(listOf("127.0.0.1", "localhost"), server.port, pin, "Studio", "mobile"))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setBody("{}"))
        try {
            val error = runCatching { multi.json("chat", "POST", JSONObject()) }.exceptionOrNull()
            assertTrue(error is java.io.IOException)
            assertEquals(1, server.requestCount)
        } finally {
            multi.close()
        }
    }

    @Test fun desktopLockRetriesOnlyOnceAndOnlyOnSamePairing() = runBlocking {
        fun locked() = MockResponse().setResponseCode(423).setBody("""{"error":{"code":"APP_LOCKED"}}""")
        server.enqueue(locked())
        server.enqueue(MockResponse().setBody("""{"locked":false}"""))
        server.enqueue(locked())
        val error = runCatching { transport.json("history") }.exceptionOrNull()
        assertEquals(423, (error as HttpFailure).status)
        listOf("history", "lock/unlock", "history").forEach {
            val request = server.takeRequest()
            assertEquals("/api/v1/$it", request.path)
            assertEquals("Bearer mobile", request.getHeader("Authorization"))
        }
    }

    @Test fun closingWorkspaceStopsActiveCallsAndRejectsFurtherRequests() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val pending = async(Dispatchers.IO) { runCatching { transport.json("history") }.exceptionOrNull() }
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        transport.close()
        transport.close()
        assertTrue(runCatching { transport.json("history") }.exceptionOrNull() is java.io.IOException)
        assertTrue(withTimeout(2_000) { pending.await() } is java.io.IOException)
        assertEquals(1, server.requestCount)
    }

    @Test fun streamIsReadAsEventsAndCanBeCancelledDuringSilence() = runBlocking {
        server.enqueue(MockResponse().setBody("data: {\"type\":\"done\"}\n\n"))
        var done = false
        transport.stream("chat", JSONObject()) { done = it.getString("type") == "done" }
        assertTrue(done)
        assertEquals("POST", server.takeRequest().method)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val silent = async(Dispatchers.IO) { transport.stream("chat", JSONObject()) {} }
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        withTimeout(2_000) { silent.cancelAndJoin() }
    }
}
