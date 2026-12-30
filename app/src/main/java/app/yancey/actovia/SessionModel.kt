package app.yancey.actovia

import android.app.Application
import android.os.SystemClock
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.net.ssl.SSLException

internal fun Application.problem(error: Exception): String = when (error) {
    is HttpFailure -> when (error.status) {
        401 -> getString(R.string.revoked)
        423 -> getString(R.string.locked)
        else -> error.detail ?: getString(R.string.http_error, error.status)
    }
    is SSLException -> getString(R.string.pin_error)
    is java.io.IOException -> getString(R.string.connection_error)
    else -> getString(R.string.response_error)
}

internal class SessionModel(private val app: Application) : AndroidViewModel(app) {
    private val vault = Vault(app)
    private var session: Vault.Session? = null
    private var timer: Job? = null
    private var operation: Job? = null
    private var stoppedAt: Long? = null

    private val preferences = app.getSharedPreferences("interface", Application.MODE_PRIVATE)
    var haptics by mutableStateOf(preferences.getBoolean("haptics", true))
        private set

    fun changeHaptics(enabled: Boolean) {
        haptics = enabled
        preferences.edit { putBoolean("haptics", enabled) }
    }

    var returning by mutableStateOf(vault.exists())
        private set
    var unlocked by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var invalidVault by mutableStateOf(false)
        private set
    var computers by mutableStateOf(emptyList<Computer>())
        private set
    var workspace by mutableStateOf<Workspace?>(null)
        private set
    var error by mutableStateOf<String?>(null)

    fun background() {
        workspace?.background = true
        stoppedAt = SystemClock.elapsedRealtime()
        timer?.cancel()
        timer = viewModelScope.launch { delay(300_000); lock() }
    }

    fun foreground() {
        workspace?.background = false
        timer?.cancel()
        stoppedAt?.let { if (SystemClock.elapsedRealtime() - it >= 300_000) lock() }
        stoppedAt = null
    }

    fun lock() {
        timer?.cancel()
        operation?.cancel()
        workspace?.close()
        workspace = null
        computers = emptyList()
        session = null
        busy = false
        unlocked = false
        returning = vault.exists()
        error = null
    }

    override fun onCleared() { workspace?.close() }

    private fun runOperation(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        operation = viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = app.problem(e)
            } finally {
                busy = false
            }
        }
    }

    fun authenticated() = runOperation {
        try {
            val opened = withContext(Dispatchers.IO) { vault.open() }
            session = opened
            unlocked = true
            invalidVault = false
            activate(opened.initial)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            invalidVault = vault.exists()
            error = app.getString(R.string.vault_error)
        }
    }

    fun reset() = runOperation {
        withContext(Dispatchers.IO) { vault.reset() }
        invalidVault = false
        returning = false
    }

    private fun activate(next: List<Computer>) {
        workspace?.close()
        computers = next
        workspace = next.firstOrNull()?.let { current ->
            Workspace(app, current) {
                if (computers.firstOrNull() === current) revoke(current)
            }
        }
    }

    private suspend fun save(next: List<Computer>) {
        val active = checkNotNull(session)
        withContext(Dispatchers.IO) { active.save(next) }
        activate(next)
    }

    private fun revoke(computer: Computer) {
        operation?.cancel()
        busy = false
        val remaining = computers - computer
        activate(remaining)
        runOperation {
            val active = checkNotNull(session)
            withContext(Dispatchers.IO) { active.save(remaining) }
            error = app.getString(R.string.revoked)
        }
    }

    fun choose(computer: Computer) = runOperation {
        if (computer in computers) save(listOf(computer) + (computers - computer))
    }

    fun unpair(computer: Computer) = runOperation {
        if (computer !in computers) return@runOperation
        val offline = withContext(Dispatchers.IO) {
            val link = Transport(computer)
            try {
                link.json("pair", "DELETE")
                false
            } catch (e: HttpFailure) {
                e.status != 401
            } catch (_: java.io.IOException) {
                true
            } finally {
                link.close()
            }
        }
        save(computers - computer)
        if (offline) error = app.getString(R.string.remove_on_desktop)
    }

    fun pair(pairing: Pairing, name: String) = runOperation {
        if (session == null || name.isBlank() || name.trim().length > 64) return@runOperation
        val computer = withContext(Dispatchers.IO) {
            val link = Transport(pairing.computer)
            try {
                val body = JSONObject().put("code", pairing.code).put("deviceName", name.trim())
                val reply = link.json("pair", "POST", body) as JSONObject
                pairing.computer.paired(reply, link.lastHost)
            } catch (e: HttpFailure) {
                if (e.status != 403 && e.status != 404) throw e
                null
            } finally {
                link.close()
            }
        }
        if (computer == null) error = app.getString(R.string.pair_expired)
        else save(listOf(computer) + computers.filterNot { it.pin == computer.pin })
    }
}
