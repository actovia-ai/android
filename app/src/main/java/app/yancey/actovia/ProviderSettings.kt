package app.yancey.actovia

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private fun addressValid(raw: String): Boolean {
    if (raw.isBlank()) return true
    val url = raw.trim().toHttpUrlOrNull() ?: return false
    return url.username.isEmpty() && url.password.isEmpty()
}

@Composable
internal fun ProviderPage(state: SettingsState) {
    val row = state.snapshot ?: return
    if ((!row.isNull("providerConfig") && row.optJSONObject("providerConfig") == null) ||
        (!row.isNull("providers") && row.optJSONObject("providers") == null)) {
        Hint(R.string.unreadable)
        return
    }
    val config = row.optJSONObject("providerConfig")
    val original = config?.string("provider")
    val provider = providersList.firstOrNull { it.name == (state.selected ?: original) }
        ?: providersList.first { it.name == "Anthropic Claude" }
    val baseline = state.providerBaseline ?: JSONObject()
    val draft = state.providerDraft
    fun field(key: String) = draft[key] ?: baseline.string(key).orEmpty()
    fun edit(key: String, value: String) {
        if (value == baseline.string(key).orEmpty()) draft.remove(key) else draft[key] = value
    }
    val originalModel = config?.string("model").orEmpty()
    val current = state.model ?: if (original == provider.name) originalModel else ""
    val key = provider.key
    val catalog = row.optJSONObject("modelCatalog")?.optJSONArray(provider.name)
    val models = remember(catalog) {
        catalog.objects().mapNotNull { item ->
            val id = item.string("id") ?: return@mapNotNull null
            id to (item.string("displayName") ?: id)
        }.toMap()
    }
    val valid = providersList.mapNotNull { it.address }.filter { it in draft || it == provider.address }
        .all { addressValid(field(it)) }
    val moved = providersList.any { p ->
        p.address != null && p.key != null && p.key !in draft && !baseline.string(p.key).isNullOrEmpty() &&
            p.destination(field(p.address)) != p.destination(baseline.string(p.address))
    }
    val changed = original != provider.name || originalModel != current || draft.isNotEmpty()
    fun selectModel(value: String) {
        state.selected = provider.name
        state.model = value
    }
    val enabled = state.ready
    Hint(R.string.providers_appliestocomputer)
    SettingsGroup {
        Picker(R.string.provider, provider.name, providersList.associate { it.name to it.name }, enabled) {
            if (it != provider.name) {
                state.selected = it.takeUnless { name -> name == original }
                state.model = null
            }
        }
        if (key == null) Hint(R.string.providers_ollamanoapikey) else {
            val stored = baseline.string(key)
            val clearing = draft[key] == ""
            val needsKey = state.secrets?.optJSONArray("needsReentry")?.let { list ->
                (0 until list.length()).any { list.optString(it) == "providers.$key" }
            } == true
            if (needsKey) Hint(R.string.api_key_reentry)
            if (!stored.isNullOrBlank()) {
                val suffix = stored.takeIf { it.startsWith("•••• ") && it.length <= 13 }?.drop(5)
                SettingValue(R.string.provider_fields_apikey,
                    if (suffix == null) stringResource(R.string.secret_saved) else "•••• $suffix")
            }
            if (!clearing) {
                OutlinedTextField(draft[key].orEmpty(), {
                    if (it.isEmpty()) draft.remove(key) else draft[key] = it
                }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    label = { Text(stringResource(if (stored == null) R.string.provider_fields_apikey else R.string.secrets_replacekey)) },
                    singleLine = true, enabled = enabled, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            } else Hint(R.string.secrets_willclear)
            if (stored != null) TextButton(onClick = {
                if (clearing) draft.remove(key) else draft[key] = ""
            }, enabled = enabled, modifier = Modifier.padding(horizontal = 6.dp)) {
                Text(stringResource(if (clearing) R.string.secrets_keep else R.string.secrets_removekey))
            }
        }
        provider.address?.let { address ->
            SettingsField(if (address == "azureOpenAiEndpoint") R.string.provider_azure_endpoint
                else R.string.provider_fields_baseurl, field(address), enabled,
                keyboard = KeyboardType.Uri) { edit(address, normalizeProviderAddress(it)) }
        }
        when (provider.name) {
            "Azure OpenAI" -> SettingsField(R.string.provider_azure_apiversion, field("azureOpenAiApiVersion"), enabled,
                keyboard = KeyboardType.Ascii) {
                edit("azureOpenAiApiVersion", it)
            }
            "Amazon Bedrock" -> SettingsField(R.string.provider_bedrock_region, field("bedrockRegion"), enabled,
                keyboard = KeyboardType.Ascii) {
                edit("bedrockRegion", it)
            }
        }
        if (!valid) Hint(R.string.invalid_url)
        if (moved) Hint(R.string.destination_changed)
        Spacer(Modifier.height(8.dp))
    }
    GroupTitle(R.string.default_model)
    SettingsGroup {
        if (models.isNotEmpty()) Picker(R.string.choose_model, current, models, enabled) { selectModel(it) }
        val label = when (provider.name) {
            "Azure OpenAI" -> R.string.provider_azure_model
            "Amazon Bedrock" -> R.string.provider_bedrock_model
            else -> R.string.model_id
        }
        SettingsField(label, current, enabled) { selectModel(it) }
        if (catalog != null && current.isNotBlank() && !models.containsKey(current)) {
            Text(stringResource(R.string.provider_model_stalewarning, current), Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall)
        }
        if (provider.canList) TextButton(onClick = { state.fetchModels(provider) },
            enabled = enabled && valid && !moved && (key == null || field(key).isNotBlank()),
            modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(stringResource(R.string.provider_model_refresh))
        }
        Spacer(Modifier.height(6.dp))
    }
    SaveSettings(enabled && changed && valid && !moved) { state.saveProvider(provider, current) }
}

@Composable
internal fun SaveSettings(enabled: Boolean, save: () -> Unit) {
    Button(onClick = save, enabled = enabled,
        modifier = Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(min = 50.dp)) { Text(stringResource(R.string.save)) }
}
