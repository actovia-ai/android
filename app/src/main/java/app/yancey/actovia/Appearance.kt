package app.yancey.actovia

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect

internal object SilentFeedback : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

// Fill, text ink and swatch for each appearance, in the same order as Models/ColorTone.swift.
internal enum class Tone(val title: Int, private val light: List<Long>, private val dark: List<Long>) {
    neutral(R.string.tone_neutral, listOf(0xFF191919,0xFF191919,0xFF8E8E93), listOf(0xFFE5E5E5,0xFFE5E5E5,0xFF98989D)),
    emerald(R.string.tone_emerald, listOf(0xFF1F7735,0xFF17682E,0xFF34C759), listOf(0xFF1B7732,0xFF70DF8C,0xFF30D158)),
    blue(R.string.tone_blue, listOf(0xFF0064E1,0xFF0058BD,0xFF0088FF), listOf(0xFF0B70DE,0xFF82BCFF,0xFF0091FF)),
    violet(R.string.tone_violet, listOf(0xFF9229A9,0xFF822395,0xFFCB30E0), listOf(0xFFA02AB1,0xFFE0A1F8,0xFFDB34F2)),
    rose(R.string.tone_rose, listOf(0xFFC42B2E,0xFFAD2025,0xFFFF383C), listOf(0xFFBF3234,0xFFFFA29E,0xFFFF4245)),
    pink(R.string.tone_pink, listOf(0xFFBE397C,0xFFA32B69,0xFFF34B9B), listOf(0xFFB73A7A,0xFFFFA4D1,0xFFF34B9B)),
    orange(R.string.tone_orange, listOf(0xFF995518,0xFF8D470F,0xFFFF8D28), listOf(0xFF96561C,0xFFFFB37B,0xFFFF9230)),
    yellow(R.string.tone_yellow, listOf(0xFF7D6400,0xFF745907,0xFFFFCC00), listOf(0xFF786500,0xFFF2CF75,0xFFFFD600));

    fun colors(base: ColorScheme, night: Boolean): ColorScheme {
        if (this == neutral) return base
        val palette = if (night) dark else light
        val ink = Color(palette[1])
        val accent = lerp(base.surface, ink, if (night) .23f else .14f)
        return base.copy(primary = ink, secondary = ink,
            tertiary = Color(palette[0]), onTertiary = Color.White,
            primaryContainer = accent, onPrimaryContainer = ink,
            secondaryContainer = accent, onSecondaryContainer = ink)
    }

    @Composable
    fun Swatch() {
        val palette = if (isSystemInDarkTheme()) dark else light
        Box(Modifier.size(20.dp).background(Color(palette[2]), CircleShape))
    }

    companion object {
        fun from(key: String?) = entries.firstOrNull { it.name == key } ?: neutral
    }
}

@Composable
internal fun ToneSettings(state: SettingsState) {
    GroupTitle(R.string.tone_hint)
    SettingsGroup {
        Column(Modifier.selectableGroup()) {
            Tone.entries.forEach { tone ->
                val chosen = state.work.tone == tone
                Row(Modifier.fillMaxWidth().selectable(chosen, enabled = state.ready, role = Role.RadioButton) {
                    if (!chosen) state.setTone(tone)
                }.heightIn(min = 54.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    tone.Swatch()
                    Text(stringResource(tone.title), Modifier.padding(start = 12.dp).weight(1f))
                    if (chosen) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

internal class ReplyAlerts(private val app: Application, private val computer: String) {
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val prefs = app.getSharedPreferences("reply-alerts", Application.MODE_PRIVATE)
    private val channel = "replies"
    var enabled by mutableStateOf(prefs.getBoolean(computer, false))
        private set

    fun allowed() = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE

    fun enable(value: Boolean) {
        if (value) manager.createNotificationChannel(
            NotificationChannel(channel, app.getString(R.string.reply_notices), NotificationManager.IMPORTANCE_DEFAULT)
        )
        enabled = value
        prefs.edit { putBoolean(computer, value) }
        if (!value) manager.cancel(computer, 1)
    }

    fun notifyReply() {
        if (!enabled || !allowed()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val intent = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        val notice = Notification.Builder(app, channel)
            .setSmallIcon(R.drawable.ic_chats).setContentIntent(intent).setAutoCancel(true)
            .setContentTitle(app.getString(R.string.app_name)).setContentText(app.getString(R.string.reply_ready))
            .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        try {
            manager.notify(computer, 1, notice)
        } catch (_: SecurityException) {
            // The permission can be revoked while a reply is in flight.
        }
    }
}

@Composable
internal fun NotificationSettings(alerts: ReplyAlerts) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(alerts.allowed()) }
    LifecycleResumeEffect(alerts) {
        allowed = alerts.allowed()
        onPauseOrDispose {}
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) alerts.enable(true)
        allowed = alerts.allowed()
    }
    SettingsGroup {
        SettingSwitch(R.string.reply_notices, alerts.enabled && allowed, detail = stringResource(R.string.notification_hint)) {
            if (it && Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                request.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                alerts.enable(it)
                allowed = alerts.allowed()
            }
        }
        if (!allowed) Hint(R.string.notification_blocked)
        TextButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }, modifier = Modifier.padding(horizontal = 6.dp)) { Text(stringResource(R.string.notification_settings)) }
    }
}
