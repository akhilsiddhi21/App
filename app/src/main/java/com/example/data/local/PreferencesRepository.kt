package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.GenerationMode
import com.example.data.model.SavedExportRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore by preferencesDataStore(name = "dff_maker_prefs")

data class UserPrefs(
    val generationMode: GenerationMode = GenerationMode.ON_DEVICE,
    val serverUrl: String = "http://10.0.2.2:8000",
    val darkTheme: Boolean = true,
    val exportHistory: List<SavedExportRecord> = emptyList()
)

class PreferencesRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val GENERATION_MODE = stringPreferencesKey("generation_mode")
        val SERVER_URL = stringPreferencesKey("server_url")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val EXPORT_HISTORY = stringPreferencesKey("export_history_json")
    }

    val prefsFlow: Flow<UserPrefs> = context.dataStore.data.map { prefs ->
        val rawHistory = prefs[Keys.EXPORT_HISTORY]
        val history = if (rawHistory.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<SavedExportRecord>>(rawHistory) }.getOrDefault(emptyList())
        }
        val mode = prefs[Keys.GENERATION_MODE]?.let { raw ->
            GenerationMode.entries.firstOrNull { it.name == raw }
        } ?: GenerationMode.ON_DEVICE
        UserPrefs(
            generationMode = mode,
            serverUrl = prefs[Keys.SERVER_URL] ?: "http://10.0.2.2:8000",
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            exportHistory = history
        )
    }

    suspend fun setGenerationMode(mode: GenerationMode) {
        context.dataStore.edit { it[Keys.GENERATION_MODE] = mode.name }
    }

    suspend fun setServerUrl(url: String) {
        val normalized = url.trim().trimEnd('/')
        context.dataStore.edit { it[Keys.SERVER_URL] = normalized }
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.dataStore.edit { it[Keys.DARK_THEME] = dark }
    }

    suspend fun addExportRecord(record: SavedExportRecord) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.EXPORT_HISTORY]?.let {
                runCatching { json.decodeFromString<List<SavedExportRecord>>(it) }.getOrDefault(emptyList())
            } ?: emptyList()
            val updated = (listOf(record) + current.filterNot { it.jobId == record.jobId }).take(30)
            prefs[Keys.EXPORT_HISTORY] = json.encodeToString(updated)
        }
    }

    suspend fun removeExportRecord(jobId: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.EXPORT_HISTORY]?.let {
                runCatching { json.decodeFromString<List<SavedExportRecord>>(it) }.getOrDefault(emptyList())
            } ?: emptyList()
            prefs[Keys.EXPORT_HISTORY] = json.encodeToString(current.filterNot { it.jobId == jobId })
        }
    }
}
