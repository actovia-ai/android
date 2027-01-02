package app.yancey.actovia

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class SettingsPage(val group: Int, val title: Int, val icon: Int) {
    Theme(R.string.general, R.string.theme, R.drawable.ic_palette),
    Tone(R.string.general, R.string.tone, R.drawable.ic_palette),
    Notifications(R.string.general, R.string.notifications, R.drawable.ic_bell),
    Connection(R.string.computer_group, R.string.connection, R.drawable.ic_computer),
    Providers(R.string.ai_group, R.string.providers, R.drawable.ic_stars),
    Tools(R.string.ai_group, R.string.tools, R.drawable.ic_tools),
    Skills(R.string.ai_group, R.string.skills, R.drawable.ic_package),
    Mcp(R.string.ai_group, R.string.mcp, R.drawable.ic_plug),
    Personality(R.string.behavior, R.string.personality, R.drawable.ic_user),
    Memory(R.string.behavior, R.string.memory, R.drawable.ic_brain),
    Profile(R.string.data_group, R.string.profile, R.drawable.ic_chart),
    Backup(R.string.data_group, R.string.backups, R.drawable.ic_drive)
}

internal class SettingsState(val work: Workspace) {
    private val api = work.api
    private val app = work.app
    private var read: Job? = null
    var page by mutableStateOf<SettingsPage?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var snapshot by mutableStateOf<JSONObject?>(null)
        private set
    var secrets by mutableStateOf<JSONObject?>(null)
        private set
    var skills by mutableStateOf<List<JSONObject>?>(null)
    var servers by mutableStateOf<List<JSONObject>?>(null)
    var serverTools by mutableStateOf<Map<String, List<JSONObject>>>(emptyMap())
    var memories by mutableStateOf<List<JSONObject>?>(null)
    var usage by mutableStateOf<JSONObject?>(null)
    var stats by mutableStateOf<UsageStats?>(null)
    var chats by mutableStateOf<Int?>(null)
    var backup by mutableStateOf<JSONObject?>(null)
    var copies by mutableStateOf<List<JSONObject>>(emptyList())
    val personalityDraft = mutableStateMapOf<String, String>()
    val providerDraft = mutableStateMapOf<String, String>()
    var selected by mutableStateOf<String?>(null)
    var model by mutableStateOf<String?>(null)
    var providerBaseline by mutableStateOf<JSONObject?>(null)
        private set

    fun open(next: SettingsPage?) {
        page = next
        error = null
        if (!saving) reload()
    }

    fun dispose() {
        read?.cancel()
        providerDraft.clear()
        personalityDraft.clear()
    }

    private fun report(e: Exception) {
        if (e is CancellationException || (e is HttpFailure && e.status == 401)) throw e
        error = when (e) {
            is UnreadableSettings -> app.getString(R.string.unreadable)
            is ChangedDestination -> app.getString(R.string.destination_changed)
            else -> app.problem(e)
        }
    }

    private suspend fun optional(path: String): Any? = try {
        api.json(path)
    } catch (e: Exception) {
        if (e is CancellationException || (e is HttpFailure && e.status == 401)) throw e
        null
    }

    fun reload() {
        if (saving) return
        read?.cancel()
        val target = page
        read = work.launch {
            loading = true
            error = null
            try {
                when (target) {
                    SettingsPage.Connection -> work.loadDevice()
                    SettingsPage.Notifications -> Unit
                    SettingsPage.Skills -> skills = (api.json("skills/installed") as JSONArray).objects()
                    SettingsPage.Mcp -> loadMcp()
                    SettingsPage.Profile -> {
                        val summary = api.json("usage") as JSONObject
                        stats = withContext(Dispatchers.Default) { UsageStats.from(summary) }
                        usage = summary
                        chats = (optional("history") as? JSONArray)?.length()
                        (optional("skills/installed") as? JSONArray)?.let { skills = it.objects() }
                    }
                    SettingsPage.Backup -> loadBackup()
                    else -> {
                        val row = work.settingsWrite.withLock { api.json("settings") as JSONObject }
                        adopt(row)
                        if (target == SettingsPage.Memory) loadMemory()
                        if (target == null || target == SettingsPage.Providers) {
                            secrets = optional("settings/secrets-status") as? JSONObject
                        }
                    }
                }
            } catch (e: Exception) {
                report(e)
            } finally {
                if (currentCoroutineContext().isActive) loading = false
            }
        }
    }

    private suspend fun loadMcp() {
        servers = (api.json("mcp") as JSONArray).objects()
        val response = optional("mcp/tools") as? JSONObject
        serverTools = response?.optJSONArray("tools").objects().associate {
            it.optString("mcpServerName") to it.optJSONArray("tools").objects()
        }
    }

    private suspend fun loadBackup() {
        backup = api.json("backup/status") as JSONObject
        copies = (api.json("backup/list") as JSONArray).objects()
    }

    private suspend fun loadMemory() {
        memories = (api.json("memory") as JSONArray).objects()
    }

    private fun adopt(row: JSONObject) {
        work.tone = Tone.from(row.string("colorTone"))
        snapshot = row
        if (providerDraft.isEmpty()) providerBaseline = row.optJSONObject("providers")
    }

    private fun write(action: suspend () -> Unit) {
        if (saving || loading) return
        val target = page
        work.launch {
            saving = true
            error = null
            try {
                action()
            } catch (e: Exception) {
                report(e)
            } finally {
                saving = false
                if (work.settings !== this@SettingsState || page != target) {
                    error?.let { work.note = it }
                    if (work.settings === this@SettingsState) reload()
                }
            }
        }
    }

    private suspend fun patch(onSaved: () -> Unit = {}, edit: SettingsPatch.() -> Unit) = work.settingsWrite.withLock {
        val fresh = api.json("settings") as JSONObject
        val body = withContext(Dispatchers.Default) { SettingsPatch(fresh).apply(edit).body }
        if (body.length() > 2) api.json("settings", "POST", body)
        onSaved()
        // Never keep a replacement key after the POST, even if a subsequent read fails.
        if (body.has("providers")) adopt(api.json("settings") as JSONObject)
        else {
            body.keys().forEach { key -> fresh.put(key, body.get(key)) }
            adopt(fresh)
        }
    }

    fun setTone(tone: Tone) = write { patch { text("colorTone", tone.name) } }
    fun tool(name: String, enabled: Boolean) = write { patch { tool(name, enabled) } }
    fun memoryOption(key: String, value: Any) = write { patch { update("memory") { it.put(key, value) } } }

    fun savePersonality() = write {
        val edits = personalityDraft.toMap()
        patch(onSaved = { personalityDraft.clear() }) { personality(edits) }
        work.note = app.getString(R.string.saved)
    }

    fun saveProvider(p: Provider, name: String) = write {
        val edits = providerDraft.toMap()
        val baseline = providerBaseline ?: JSONObject()
        val config = snapshot?.optJSONObject("providerConfig")
        val changed = config?.string("provider") != p.name || config.string("model").orEmpty() != name.trim()
        val list = snapshot?.optJSONObject("modelCatalog")?.optJSONArray(p.name)
        patch(onSaved = {
            providerDraft.clear()
            selected = null
            model = null
            if (edits.isNotEmpty()) snapshot = null
        }) { provider(p, name.trim(), changed, edits, baseline, list) }
        work.note = app.getString(R.string.saved)
        secrets = optional("settings/secrets-status") as? JSONObject
    }

    fun fetchModels(p: Provider) = write {
        val base = providerBaseline ?: JSONObject()
        val address = p.address?.let { providerDraft[it] ?: base.string(it) }?.trim()?.ifBlank { null }
        val key = p.key?.let { providerDraft[it] ?: base.string(it) }?.trim()
        if (p.address != null && key?.startsWith("••••") == true &&
            p.destination(address) != p.destination(base.string(p.address))) throw ChangedDestination()
        val request = JSONObject().put("provider", p.name).put("baseUrl", address).put("apiKey", key)
        val list = (api.json("settings/models", "POST", request) as JSONObject).getJSONArray("models")
        patch { update("modelCatalog") { it.put(p.name, list) } }
        work.note = app.getString(R.string.models_found, list.length())
    }

    fun toggle(item: JSONObject, active: Boolean) = write {
        val body = JSONObject().put("isActive", active)
        when (page) {
            SettingsPage.Skills -> {
                api.json("skills/${item.segment("slug")}/toggle", "PATCH", body)
                skills = (api.json("skills/installed") as JSONArray).objects()
            }
            SettingsPage.Mcp -> {
                api.json("mcp/${item.segment()}", "PUT", body)
                loadMcp()
            }
            SettingsPage.Memory -> {
                api.json("memory/${item.segment()}", "PATCH", body)
                loadMemory()
            }
            else -> Unit
        }
    }

    fun saveMemory(item: JSONObject?, draft: MemoryDraft, done: () -> Unit) = write {
        val body = draft.body(item?.let { MemoryDraft(it) })
        if (item == null) api.json("memory", "POST", body)
        else if (body.length() > 0) api.json("memory/${item.segment()}", "PATCH", body)
        done()
        loadMemory()
    }

    fun deleteMemory(item: JSONObject, done: () -> Unit) = write {
        api.json("memory/${item.segment()}", "DELETE", query = mapOf("hard" to "true"))
        done()
        loadMemory()
    }

    fun backupNow() = write {
        if (work.backingUp) return@write
        work.backingUp = true
        try {
            work.settingsWrite.withLock { api.json("backup/now", "POST", JSONObject()) }
            work.note = app.getString(R.string.backup_done)
            if (work.settings === this@SettingsState) loadBackup()
            else work.settings?.takeIf { it.page == SettingsPage.Backup }?.reload()
        } finally {
            work.backingUp = false
        }
    }

    private fun JSONObject.segment(key: String = "id"): String =
        getString(key).also { require(it.isNotBlank() && '/' !in it && it != "." && it != "..") }
}
