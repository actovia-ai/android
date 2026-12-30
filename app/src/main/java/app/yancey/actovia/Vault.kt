package app.yancey.actovia

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// The Android Keystore key can unwrap the session key only after a strong biometric
// or screen lock. The session key lets us persist changes during a long foreground
// session without repeatedly asking for a fingerprint. No chat data goes to disk.
internal class Vault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "computers.v1"))
    private val alias = "actovia.computers.v1"
    private val transformation = "AES/GCM/NoPadding"

    fun exists() = file.baseFile.exists()

    private fun wrappingKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(!exists())
        val spec = KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(
                60, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
            ).build()
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    private fun encrypt(key: SecretKey, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == 12)
        return cipher.iv + cipher.doFinal(bytes)
    }

    private fun decrypt(key: SecretKey, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }

    @Synchronized
    fun open(): Session {
        val key = wrappingKey()
        if (!exists()) {
            val fresh = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            return Session(fresh, encrypt(key, fresh.encoded), emptyList())
        }
        val bytes = file.readFully()
        // 12 byte nonce + 32 byte key + 16 byte GCM tag
        val header = bytes.copyOfRange(0, 60)
        val session = SecretKeySpec(decrypt(key, header), "AES")
        val data = decrypt(session, bytes.copyOfRange(60, bytes.size))
        return Session(session, header, JSONArray(String(data, Charsets.UTF_8)).objects().map(Computer::decode))
    }

    inner class Session(
        private val key: SecretKey, private val header: ByteArray, val initial: List<Computer>,
    ) {
        fun save(computers: List<Computer>) = synchronized(this@Vault) {
            val bytes = JSONArray(computers.map { it.encode() }).toString().toByteArray()
            val sealed = encrypt(key, bytes)
            val out = file.startWrite()
            try {
                out.write(header)
                out.write(sealed)
                file.finishWrite(out)
            } catch (error: Exception) {
                file.failWrite(out)
                throw error
            }
        }
    }

    @Synchronized
    fun reset() {
        file.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }
}
