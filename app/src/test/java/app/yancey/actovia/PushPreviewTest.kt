package app.yancey.actovia

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PushPreviewTest {
    private val key = SecretKeySpec(ByteArray(32) { 11 }, "AES")
    private val sender = "paired computer"

    private fun envelope(id: String, kind: String): String {
        val iv = ByteArray(12) { 7 }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD("actovia.preview.v1".toByteArray())
        val content = """{"id":"$id","kind":"$kind","title":"旅行","body":"A reply"}""".toByteArray()
        val plain = ByteArray(1536) { 32 }.also { content.copyInto(it) }
        val hash = MessageDigest.getInstance("SHA-256").digest(sender.toByteArray())
        return Base64.getEncoder().encodeToString(hash.copyOf(16) + iv + cipher.doFinal(plain))
    }

    @Test fun desktopEnvelopeOpensOnlyForTheRightPairing() {
        val box = envelope("id-1", "chat")
        val result = requireNotNull(PushPreview.open(sender, box, key))
        assertEquals("旅行", result.thread.title)
        assertEquals("A reply", result.body)
        assertFalse(result.thread.group)
        assertNull(PushPreview.open("other", box, key))
        assertNull(PushPreview.open(sender, box, SecretKeySpec(ByteArray(32), "AES")))
        assertNull(PushPreview.open(sender, box.replaceRange(60, 64, "abcd"), key))
        assertNull(PushPreview.open(sender, "bad", key))
    }

    @Test fun destinationsAreRestrictedToKnownThreadTypes() {
        assertNull(PushPreview.open(sender, envelope("../other", "chat"), key))
        assertNull(PushPreview.open(sender, envelope("id", "url"), key))
        assertTrue(requireNotNull(PushPreview.open(sender, envelope("abc", "group"), key)).thread.group)
    }
}
