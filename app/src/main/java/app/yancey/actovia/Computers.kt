package app.yancey.actovia

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
internal fun PairScreen(session: SessionModel, back: Boolean, close: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    var paste by rememberSaveable { mutableStateOf(false) }
    var cameraDenied by rememberSaveable { mutableStateOf(false) }
    var link by remember { mutableStateOf<Pairing?>(null) }
    var name by remember { mutableStateOf(Build.MODEL.take(64)) }
    val prompt = stringResource(R.string.scan_hint)
    val invalid = stringResource(R.string.invalid_link)
    fun accept(raw: String) {
        link = Pairing.parse(raw)
        if (link == null) session.error = invalid else typed = ""
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { accept(it) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraDenied = !granted
        paste = !granted
        if (granted) {
            typed = ""
            scanner.launch(
                ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setBeepEnabled(false).setOrientationLocked(false).setPrompt(prompt)
            )
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (back) Action(Icons.AutoMirrored.Rounded.ArrowBack, R.string.back, !session.busy, close)
        CenterPage {
            val target = link
            OdyMark(72)
            Text(target?.computer?.name ?: stringResource(R.string.pair_title),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center)
            if (target == null) {
                Text(stringResource(when {
                    cameraDenied -> R.string.camera_denied
                    paste -> R.string.paste_hint
                    else -> R.string.pair_hint
                }), textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (paste) {
                    OutlinedTextField(typed, { typed = it.take(8192) }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.link)) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                }
                Button(onClick = {
                    if (paste) accept(typed) else camera.launch(Manifest.permission.CAMERA)
                }, enabled = !paste || typed.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Icon(if (paste) ImageVector.vectorResource(R.drawable.ic_link) else ImageVector.vectorResource(R.drawable.ic_qr_code_scanner), null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (paste) R.string.next else R.string.scan))
                }
                TextButton(onClick = {
                    if (paste) camera.launch(Manifest.permission.CAMERA) else paste = true
                }) {
                    Text(stringResource(if (paste) R.string.scan else R.string.paste))
                }
            } else {
                Text(stringResource(R.string.trust, target.computer.hosts.first()), textAlign = TextAlign.Center)
                OutlinedTextField(name, { name = it.take(64) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.device_name)) }, singleLine = true)
                Button(onClick = { session.pair(target, name) }, enabled = !session.busy && name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.pair)) }
                TextButton(onClick = { link = null }, enabled = !session.busy) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
}

@Composable
internal fun ConnectionSettings(session: SessionModel, work: Workspace, pair: () -> Unit) {
    var remove by remember { mutableStateOf<Computer?>(null) }
    var rename by remember { mutableStateOf(false) }
    Column {
        Text(stringResource(R.string.computers), Modifier.padding(16.dp), fontWeight = FontWeight.Bold)
        session.computers.forEach { computer ->
            val current = work.computer === computer
            ListItem(
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                headlineContent = { Text(computer.name) },
                supportingContent = { Text(computer.hosts.first()) },
                leadingContent = { Icon(if (current) Icons.Rounded.CheckCircle else ImageVector.vectorResource(R.drawable.ic_computer), null) },
                trailingContent = { Action(ImageVector.vectorResource(R.drawable.ic_link_off), R.string.unpair, !session.busy) { remove = computer } },
                modifier = Modifier.clickable(!current && !session.busy) { session.choose(computer) }
            )
        }
        TextButton(onClick = pair, enabled = !session.busy) {
            Icon(Icons.Rounded.Add, null)
            Text(stringResource(R.string.pair_title))
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        ListItem(
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            headlineContent = { Text(stringResource(R.string.device_name)) },
            supportingContent = { Text(work.deviceName) },
            trailingContent = { Icon(Icons.Rounded.Edit, null) },
            modifier = Modifier.clickable(work.deviceName.isNotBlank()) { rename = true }
        )
        ListItem(
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            headlineContent = { Text(stringResource(R.string.lock_now)) },
            leadingContent = { Icon(Icons.Rounded.Lock, null) },
            modifier = Modifier.clickable(enabled = !session.busy) { session.lock() }
        )
        Text("Actovia · ${BuildConfig.VERSION_NAME}", Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    remove?.let {
        Confirm(R.string.unpair, stringResource(R.string.forget_hint, it.name), { remove = null }) {
            session.unpair(it)
        }
    }
    if (rename) EditName(R.string.device_name, work.deviceName, 64, { rename = false }) { work.renameDevice(it) }
}
