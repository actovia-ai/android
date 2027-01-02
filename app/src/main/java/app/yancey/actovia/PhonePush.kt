package app.yancey.actovia

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

// Only the preview key is usable while the app is locked. Pairing credentials
// remain in the separate biometric vault. Never store the FCM token here.
private const val channel = "actovia.remote"
private const val path = "pair/push"
private fun preferences(context: Context) = context.getSharedPreferences("remote-push", Context.MODE_PRIVATE)
private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
private fun alias(pin: String) = "actovia.push.$pin"
private fun previewKey(pin: String) = store().getKey(alias(pin), null) as? SecretKey

internal class PhonePush(private val work: Workspace) {
    private val app = work.app
    private val pin = work.computer.pin
    private val prefs = preferences(app)
    private val manager = app.getSystemService(NotificationManager::class.java)
    val supported = FirebaseApp.getApps(app).isNotEmpty() &&
        GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(app) == ConnectionResult.SUCCESS
    var enabled by mutableStateOf(prefs.getBoolean("enabled.$pin", false))
        private set
    var offer by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var hint by mutableStateOf<Int?>(null)
        private set

    fun allowed() = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE

    fun dismiss() {
        offer = false
        prefs.edit { putBoolean("asked.$pin", true) }
    }

    fun toggle(value: Boolean) {
        if (busy) return
        dismiss()
        if (!value) {
            enabled = false
            prefs.edit {
                putBoolean("enabled.$pin", false)
                putBoolean("removing.$pin", true)
            }
            manager.cancel(pin, 2)
        }
        refresh(value)
    }

    fun refresh(requested: Boolean = false) {
        if (!supported || busy) return
        val removing = prefs.getBoolean("removing.$pin", false)
        if (!requested && !enabled && !removing && prefs.getBoolean("asked.$pin", false)) return
        busy = true
        work.launch {
            try {
                hint = null
                val sender = prefs.getString("sender.$pin", null)
                if (removing && !requested) {
                    withContext(Dispatchers.IO) { store().deleteEntry(alias(pin)) }
                    val current = (work.api.json(path) as JSONObject).string("sender")
                    if (sender != null && sender == current) {
                        work.api.json(path, "POST", JSONObject().put("sender", sender).put("registered", false))
                    }
                    prefs.edit { remove("removing.$pin"); remove("sender.$pin") }
                    return@launch
                }
                val status = work.api.json(path, query = mapOf("status" to "1")) as JSONObject
                if (!status.optBoolean("enabled")) {
                    if (requested || enabled) hint = R.string.push_desktop
                    return@launch
                }
                if (!requested && !enabled) {
                    if (!prefs.getBoolean("asked.$pin", false)) offer = true
                    return@launch
                }
                if (!allowed()) { hint = R.string.notification_blocked; return@launch }
                val address = work.api.json(path) as JSONObject
                val target = requireNotNull(address.string("sender"))
                // Token rotation does not rotate the preview key. Queued alerts
                // must still open after the next daily registration refresh.
                val reuse = target == sender && withContext(Dispatchers.IO) { previewKey(pin) != null }
                if (!requested && reuse && status.optBoolean("registered") &&
                    System.currentTimeMillis() - prefs.getLong("updated.$pin", 0) in 0L..86_400_000L) return@launch

                manager.createNotificationChannel(NotificationChannel(channel,
                    app.getString(R.string.push_title), NotificationManager.IMPORTANCE_DEFAULT))
                val token = withContext(Dispatchers.IO) {
                    Tasks.await(FirebaseMessaging.getInstance().token, 12, TimeUnit.SECONDS)
                }
                val key = if (reuse) null else ByteArray(32).also { SecureRandom().nextBytes(it) }
                try {
                    val payload = JSONObject().put("sender", target).put("token", token)
                    if (key != null) payload.put("previewKey", Base64.getEncoder().encodeToString(key))
                    check((work.api.json(path, "POST", payload) as JSONObject).optBoolean("ok"))
                    if (key != null) withContext(Dispatchers.IO) {
                        val protection = KeyProtection.Builder(KeyProperties.PURPOSE_DECRYPT)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
                        store().setEntry(alias(pin), KeyStore.SecretKeyEntry(SecretKeySpec(key, "AES")), protection)
                    }
                } finally {
                    key?.fill(0)
                }
                prefs.edit {
                    putString("sender.$pin", target)
                    putBoolean("enabled.$pin", true)
                    putLong("updated.$pin", System.currentTimeMillis())
                    remove("removing.$pin")
                }
                enabled = true
            } catch (e: Exception) {
                if (e is CancellationException || e is HttpFailure && e.status == 401) throw e
                if (requested || enabled || removing) hint = R.string.push_failed
            } finally {
                busy = false
                if (requested && work.settings == null) hint?.let { work.note = app.getString(it) }
            }
        }
    }

    companion object {
        fun forget(app: Application, pin: String) {
            val prefs = preferences(app)
            prefs.edit { prefs.all.keys.filter { it.endsWith(".$pin") }.forEach { remove(it) } }
            app.getSystemService(NotificationManager::class.java).cancel(pin, 2)
            runCatching { store().deleteEntry(alias(pin)) }
        }

        fun reset(app: Application) {
            preferences(app).all.keys.filter { it.startsWith("sender.") }
                .forEach { forget(app, it.removePrefix("sender.")) }
            preferences(app).edit { clear() }
        }

        fun destination(app: Application, intent: Intent, computer: Computer): ThreadRef? {
            val pin = computer.pin
            val prefs = preferences(app)
            if (!prefs.getBoolean("enabled.$pin", false)) return null
            val sender = prefs.getString("sender.$pin", null) ?: return null
            val box = intent.getStringExtra("actoviaBox") ?: return null
            val key = runCatching { previewKey(pin) }.getOrNull() ?: return null
            return PushPreview.open(sender, box, key)?.thread
        }
    }
}

class ActoviaMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        // Rebind over the authenticated connection once the user unlocks.
        val prefs = preferences(this)
        prefs.edit { prefs.all.keys.filter { it.startsWith("updated.") }.forEach { remove(it) } }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val label = when (data["event"]) {
            "test" -> R.string.push_test
            "scheduled" -> R.string.push_scheduled
            "chat" -> R.string.reply_ready
            "group-complete" -> R.string.push_group_complete
            "group-question" -> R.string.push_group_question
            "group-error" -> R.string.push_group_error
            else -> return
        }
        val prefs = preferences(this)
        val row = prefs.all.entries.firstOrNull { (name, sender) ->
            name.startsWith("sender.") && sender is String && PushPreview.tag(sender) == data["tag"]
        } ?: return
        val pin = row.key.removePrefix("sender.")
        if (!prefs.getBoolean("enabled.$pin", false)) return
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val id = data["id"] ?: return
        if (prefs.getString("last.$pin", null) == id) return
        val box = data["box"]
        val preview = if (box == null) null else runCatching {
            PushPreview.open(row.value as String, box, requireNotNull(previewKey(pin)))
        }.getOrNull()
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setIdentifier(data["id"])
        if (preview != null) intent.putExtra("actoviaBox", box)
        val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_chats)
            .setContentIntent(pending).setAutoCancel(true)
            .setContentTitle(preview?.thread?.title?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name))
            .setContentText(preview?.body?.takeIf { it.isNotBlank() } ?: getString(label))
            .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        try {
            manager.notify(pin, 2, notification)
            prefs.edit { putString("last.$pin", id) }
        } catch (_: SecurityException) { /* permission changed */ }
    }
}
