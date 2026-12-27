package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.AppLanguage
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "download_settings")

data class UserSettings(
    val defaultThreads: Int = 8,
    val maxConcurrentDownloads: Int = 3,
    val autoCatchClipboard: Boolean = true,
    val autoSniffBrowserMedia: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val wifiOnly: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.VI
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_THREADS = intPreferencesKey("default_threads")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent_downloads")
        val AUTO_CATCH_CLIPBOARD = booleanPreferencesKey("auto_catch_clipboard")
        val AUTO_SNIFF_MEDIA = booleanPreferencesKey("auto_sniff_browser_media")
        val AD_BLOCK_ENABLED = booleanPreferencesKey("ad_block_enabled")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("app_language")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            defaultThreads = (prefs[Keys.DEFAULT_THREADS] ?: 8).coerceIn(1, 16),
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 3).coerceIn(1, 5),
            autoCatchClipboard = prefs[Keys.AUTO_CATCH_CLIPBOARD] ?: true,
            autoSniffBrowserMedia = prefs[Keys.AUTO_SNIFF_MEDIA] ?: true,
            adBlockEnabled = prefs[Keys.AD_BLOCK_ENABLED] ?: true,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            language = runCatching {
                AppLanguage.valueOf(prefs[Keys.LANGUAGE] ?: AppLanguage.VI.name)
            }.getOrDefault(AppLanguage.VI)
        )
    }

    suspend fun setDefaultThreads(threads: Int) {
        context.dataStore.edit { it[Keys.DEFAULT_THREADS] = threads.coerceIn(1, 16) }
    }

    suspend fun setMaxConcurrentDownloads(count: Int) {
        context.dataStore.edit { it[Keys.MAX_CONCURRENT] = count.coerceIn(1, 5) }
    }

    suspend fun setAutoCatchClipboard(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CATCH_CLIPBOARD] = enabled }
    }

    suspend fun setAutoSniffBrowserMedia(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SNIFF_MEDIA] = enabled }
    }

    suspend fun setAdBlockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AD_BLOCK_ENABLED] = enabled }
    }

    suspend fun setWifiOnly(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.dataStore.edit { it[Keys.LANGUAGE] = language.name }
    }
}
