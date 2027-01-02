package app.yancey.actovia

import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private val session by viewModels<SessionModel>()
    private var prompt: CancellationSignal? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) session.openPush(intent)
        enableEdgeToEdge()
        // Keep private conversations out of Overview while allowing intentional sharing.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            ActoviaTheme(session.workspace?.tone ?: Tone.neutral, session.theme, session.haptics) {
                Surface(Modifier.fillMaxSize()) {
                    App(session, ::authenticate)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        session.openPush(intent)
    }

    override fun onStart() {
        super.onStart()
        session.foreground()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) session.background()
    }

    override fun onDestroy() {
        prompt?.cancel()
        super.onDestroy()
    }

    private fun authenticate() {
        if (prompt != null) return
        val signal = CancellationSignal()
        prompt = signal
        BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.unlock))
            .setSubtitle(getString(R.string.authenticate))
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build().authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompt = null
                    if (!isDestroyed) session.authenticated()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    prompt = null
                    if (!isDestroyed) session.error = errString.toString()
                }
            })
    }
}

private val appType = Typography().let {
    it.copy(
        titleLarge = it.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        titleMedium = it.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleSmall = it.titleSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        bodyLarge = it.bodyLarge.copy(lineHeight = 25.sp, letterSpacing = 0.sp),
        bodyMedium = it.bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = 0.sp),
        labelLarge = it.labelLarge.copy(letterSpacing = 0.sp),
        labelMedium = it.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
    )
}

@Composable
internal fun ActoviaTheme(tone: Tone = Tone.neutral, theme: ThemeMode = ThemeMode.system, haptics: Boolean = true, content: @Composable () -> Unit) {
    val night = when (theme) {
        ThemeMode.system -> isSystemInDarkTheme()
        ThemeMode.light -> false
        ThemeMode.dark -> true
    }
    val palette = if (night) darkColorScheme(
        surface = Color(0xFF191814), background = Color(0xFF191814),
        primary = Color(0xFFFFD361), onPrimary = Color(0xFF302408),
        secondaryContainer = Color(0xFF534623), onSecondaryContainer = Color(0xFFFFE5A7),
        primaryContainer = Color(0xFF473A20), onPrimaryContainer = Color(0xFFFFE5A7),
        secondary = Color(0xFFFAD16A), onSecondary = Color(0xFF302408),
        tertiary = Color(0xFFFFD361), onTertiary = Color(0xFF302408),
        surfaceContainerLowest = Color(0xFF282722), surfaceContainerLow = Color(0xFF201F1B),
        surfaceContainer = Color(0xFF302F29), surfaceContainerHigh = Color(0xFF39372F),
        surfaceContainerHighest = Color(0xFF414039),
        outline = Color(0xFFA9A497), outlineVariant = Color(0xFF49463E),
        onSurface = Color(0xFFF4F1EB), onSurfaceVariant = Color(0xFFC6C1B5)
    ) else lightColorScheme(
        surface = Color(0xFFFFFCF6), background = Color(0xFFFFFCF6),
        primary = Color(0xFF302A21), onPrimary = Color.White,
        secondaryContainer = Color(0xFFEAE6DB), onSecondaryContainer = Color(0xFF302A21),
        primaryContainer = Color(0xFFFFEDBF), onPrimaryContainer = Color(0xFF473411),
        secondary = Color(0xFF89600B), onSecondary = Color.White,
        tertiary = Color(0xFFFFD361), onTertiary = Color(0xFF302408),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAF8F2),
        surfaceContainer = Color(0xFFF0EEE7), surfaceContainerHigh = Color(0xFFF2EEE5),
        surfaceContainerHighest = Color(0xFFEAE6DB),
        outline = Color(0xFF757063), outlineVariant = Color(0xFFE2DED3),
        onSurface = Color(0xFF25231E), onSurfaceVariant = Color(0xFF6C665A)
    )
    val feedback = if (haptics) androidx.compose.ui.platform.LocalHapticFeedback.current else SilentFeedback
    CompositionLocalProvider(androidx.compose.ui.platform.LocalHapticFeedback provides feedback) {
        MaterialTheme(colorScheme = tone.colors(palette, night), typography = appType, content = content)
    }
}

@Composable
internal fun OdyMark(size: Int) {
    Image(painterResource(R.drawable.actovia), null, Modifier.size(size.dp))
}

@Composable
internal fun Action(icon: ImageVector, label: Int, enabled: Boolean = true, click: () -> Unit) {
    IconButton(onClick = click, enabled = enabled) { Icon(icon, stringResource(label), Modifier.size(22.dp)) }
}

@Composable
private fun App(session: SessionModel, authenticate: () -> Unit) {
    val workspace = session.workspace
    val settings = workspace?.settings
    var pairing by remember(workspace) { mutableStateOf(false) }
    val snackbar = remember(workspace) { SnackbarHostState() }
    if (workspace != null) PhonePushPrompt(workspace, !pairing && settings == null && !session.busy)
    val note = session.error ?: workspace?.note
    LaunchedEffect(note) {
        if (note != null) {
            snackbar.showSnackbar(note)
            if (session.error == note) session.error = null
            if (workspace?.note == note) workspace?.note = null
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar, Modifier.safeDrawingPadding()) },
    ) { padding ->
        // The drawer draws behind both system bars. Its content and the chat apply insets separately.
        val home = session.unlocked && workspace != null && !pairing && settings == null
        Box(Modifier.fillMaxSize().padding(padding).then(if (home) Modifier else Modifier.safeDrawingPadding())) {
            when {
                !session.unlocked -> Welcome(session, authenticate)
                workspace == null || pairing -> {
                    BackHandler(enabled = workspace != null && !session.busy) { pairing = false }
                    PairScreen(session, workspace != null) { pairing = false }
                }
                settings != null -> Settings(session, settings) { pairing = true }
                else -> Home(workspace, workspace::openSettings)
            }
            if (session.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun CenterPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content
        )
    }
}

@Composable
private fun Welcome(session: SessionModel, authenticate: () -> Unit) {
    var reset by remember { mutableStateOf(false) }
    CenterPage {
        OdyMark(84)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold)
        Text(stringResource(if (session.returning) R.string.unlock_hint else R.string.welcome),
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Button(onClick = authenticate, enabled = !session.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
            Icon(ImageVector.vectorResource(R.drawable.ic_fingerprint), null)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(if (session.returning) R.string.unlock else R.string.begin))
        }
        if (session.invalidVault) {
            TextButton(onClick = { reset = true }) { Text(stringResource(R.string.reset)) }
        }
    }
    if (reset) Confirm(R.string.reset, stringResource(R.string.reset_hint), { reset = false }) {
        session.reset()
    }
}

@Composable
internal fun Confirm(title: Int, detail: String, dismiss: () -> Unit, action: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(stringResource(title)) },
        text = { Text(detail) },
        confirmButton = {
            TextButton(onClick = { dismiss(); action() }) {
                Text(stringResource(title), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
internal fun EditName(title: Int, initial: String, max: Int, dismiss: () -> Unit, save: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(stringResource(title)) },
        text = { OutlinedTextField(value, { value = it.take(max) }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { dismiss(); save(value.trim()) }, enabled = value.isNotBlank()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } }
    )
}
