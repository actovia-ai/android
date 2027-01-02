package app.yancey.actovia

import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class PushPreview(val thread: ThreadRef, val body: String) {
    companion object {
        fun tag(sender: String): String = MessageDigest.getInstance("SHA-256")
            .digest(sender.toByteArray()).joinToString("") { "%02x".format(it) }

        // Keep in sync with the fixed-size envelope sent to both mobile clients.
        fun open(sender: String, encoded: String, key: SecretKey): PushPreview? = runCatching {
            require(encoded.length == 2108)
            val bytes = Base64.getDecoder().decode(encoded)
            val hash = MessageDigest.getInstance("SHA-256").digest(sender.toByteArray())
            require(bytes.size == 1580 && bytes.copyOfRange(0, 16).contentEquals(hash.copyOf(16)))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 16, 12))
            cipher.updateAAD("actovia.preview.v1".toByteArray())
            val row = JSONObject(String(cipher.doFinal(bytes, 28, bytes.size - 28), Charsets.UTF_8))
            val id = row.getString("id")
            val kind = row.getString("kind")
            require(Regex("[a-zA-Z0-9_-]{1,64}").matches(id) && kind in setOf("chat", "group"))
            PushPreview(ThreadRef(id, row.optString("title"), group = kind == "group"), row.optString("body"))
        }.getOrNull()
    }
}
