package com.example.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.IdeSettings
import com.example.core.model.LinuxModuleState
import com.example.core.model.LspServerConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.jcodeDataStore: DataStore<Preferences> by preferencesDataStore(name = "jcode_settings")

class SettingsRepository(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val IDE_SETTINGS = stringPreferencesKey("ide_settings_json")
        val RECENT_FILES = stringPreferencesKey("recent_files_json")
        val SAF_WORKSPACES = stringPreferencesKey("saf_workspaces_json")
        val ACTIVE_PROJECT_ID = stringPreferencesKey("active_project_id")
        val LSP_CONFIGS = stringPreferencesKey("lsp_configs_json")
        val LINUX_STATE = stringPreferencesKey("linux_module_state_json")
        val HIDDEN_PROJECT_IDS = stringPreferencesKey("hidden_project_ids_json")
        val SHARED_STORAGE_URIS = stringPreferencesKey("shared_storage_uris_json")
        val CUSTOM_PROJECT_PATHS = stringPreferencesKey("custom_project_paths_json")
    }

    val settingsFlow: Flow<IdeSettings> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.IDE_SETTINGS]?.let { raw ->
            runCatching { json.decodeFromString<IdeSettings>(raw) }.getOrNull()
        } ?: IdeSettings()
    }

    val recentFilesFlow: Flow<List<String>> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.RECENT_FILES]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val safWorkspaceUrisFlow: Flow<List<String>> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.SAF_WORKSPACES]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val sharedStorageUrisFlow: Flow<List<String>> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.SHARED_STORAGE_URIS]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val hiddenProjectIdsFlow: Flow<Set<String>> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.HIDDEN_PROJECT_IDS]?.let { raw ->
            runCatching { json.decodeFromString<Set<String>>(raw) }.getOrNull()
        } ?: emptySet()
    }

    val customProjectPathsFlow: Flow<Set<String>> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.CUSTOM_PROJECT_PATHS]?.let { raw ->
            runCatching { json.decodeFromString<Set<String>>(raw) }.getOrNull()
        } ?: emptySet()
    }

    val activeProjectIdFlow: Flow<String?> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_PROJECT_ID]
    }

    val lspConfigsFlow: Flow<List<LspServerConfig>> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.LSP_CONFIGS]?.let { raw ->
            runCatching { json.decodeFromString<List<LspServerConfig>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val linuxModuleStateFlow: Flow<LinuxModuleState> = context.jcodeDataStore.data.map { prefs ->
        prefs[Keys.LINUX_STATE]?.let { raw ->
            runCatching { json.decodeFromString<LinuxModuleState>(raw) }.getOrNull()
        } ?: LinuxModuleState()
    }

    suspend fun updateSettings(transform: (IdeSettings) -> IdeSettings) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.IDE_SETTINGS]?.let { raw ->
                runCatching { json.decodeFromString<IdeSettings>(raw) }.getOrNull()
            } ?: IdeSettings()
            prefs[Keys.IDE_SETTINGS] = json.encodeToString(transform(current))
        }
    }

    suspend fun addRecentFile(pathOrUri: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_FILES]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
            } ?: emptyList()
            val updated = (listOf(pathOrUri) + current.filterNot { it == pathOrUri }).take(15)
            prefs[Keys.RECENT_FILES] = json.encodeToString(updated)
        }
    }

    suspend fun addSafWorkspaceUri(uri: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.SAF_WORKSPACES]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
            } ?: emptyList()
            val updated = (listOf(uri) + current.filterNot { it == uri }).distinct()
            prefs[Keys.SAF_WORKSPACES] = json.encodeToString(updated)
        }
    }

    suspend fun removeSafWorkspaceUri(uri: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.SAF_WORKSPACES]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
            } ?: emptyList()
            prefs[Keys.SAF_WORKSPACES] = json.encodeToString(current.filterNot { it == uri })
        }
    }

    suspend fun addSharedStorageUri(uri: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.SHARED_STORAGE_URIS]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
            } ?: emptyList()
            val updated = (listOf(uri) + current.filterNot { it == uri }).distinct()
            prefs[Keys.SHARED_STORAGE_URIS] = json.encodeToString(updated)
        }
    }

    suspend fun removeSharedStorageUri(uri: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.SHARED_STORAGE_URIS]?.let { raw ->
                runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
            } ?: emptyList()
            prefs[Keys.SHARED_STORAGE_URIS] = json.encodeToString(current.filterNot { it == uri })
        }
    }

    suspend fun hideProjectId(id: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.HIDDEN_PROJECT_IDS]?.let { raw ->
                runCatching { json.decodeFromString<Set<String>>(raw) }.getOrNull()
            } ?: emptySet()
            prefs[Keys.HIDDEN_PROJECT_IDS] = json.encodeToString(current + id)
        }
    }

    suspend fun unhideProjectId(id: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.HIDDEN_PROJECT_IDS]?.let { raw ->
                runCatching { json.decodeFromString<Set<String>>(raw) }.getOrNull()
            } ?: emptySet()
            prefs[Keys.HIDDEN_PROJECT_IDS] = json.encodeToString(current - id)
        }
    }

    suspend fun addCustomProjectPath(path: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_PROJECT_PATHS]?.let { raw ->
                runCatching { json.decodeFromString<Set<String>>(raw) }.getOrNull()
            } ?: emptySet()
            prefs[Keys.CUSTOM_PROJECT_PATHS] = json.encodeToString(current + path)
        }
    }

    suspend fun removeCustomProjectPath(path: String) {
        context.jcodeDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_PROJECT_PATHS]?.let { raw ->
                runCatching { json.decodeFromString<Set<String>>(raw) }.getOrNull()
            } ?: emptySet()
            prefs[Keys.CUSTOM_PROJECT_PATHS] = json.encodeToString(current - path)
        }
    }

    suspend fun setActiveProjectId(id: String) {
        context.jcodeDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_PROJECT_ID] = id
        }
    }

    suspend fun saveLspConfigs(configs: List<LspServerConfig>) {
        context.jcodeDataStore.edit { prefs ->
            prefs[Keys.LSP_CONFIGS] = json.encodeToString(configs)
        }
    }

    suspend fun saveLinuxModuleState(state: LinuxModuleState) {
        context.jcodeDataStore.edit { prefs ->
            prefs[Keys.LINUX_STATE] = json.encodeToString(state)
        }
    }
}
