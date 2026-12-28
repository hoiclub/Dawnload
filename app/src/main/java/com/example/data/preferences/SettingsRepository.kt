package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.AppLanguage
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "download_settings")

enum class DownloadFolderMode {
    DOWNLOAD_SUBFOLDER,
    DOWNLOADS_ROOT,
    CUSTOM_TREE
}

data class UserSettings(
    val defaultThreads: Int = 8,
    val maxConcurrentDownloads: Int = 3,
    val speedLimitBytesPerSec: Long = 0L,
    val autoCatchClipboard: Boolean = true,
    val autoSniffBrowserMedia: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val wifiOnly: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.VI,
    val downloadFolderMode: DownloadFolderMode = DownloadFolderMode.DOWNLOAD_SUBFOLDER,
    val customFolderUri: String? = null,
    val customFolderDisplayName: String? = null
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_THREADS = intPreferencesKey("default_threads")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent_downloads")
        val SPEED_LIMIT_BPS = longPreferencesKey("speed_limit_bytes_per_sec")
        val AUTO_CATCH_CLIPBOARD = booleanPreferencesKey("auto_catch_clipboard")
        val AUTO_SNIFF_MEDIA = booleanPreferencesKey("auto_sniff_browser_media")
        val AD_BLOCK_ENABLED = booleanPreferencesKey("ad_block_enabled")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("app_language")
        val DOWNLOAD_FOLDER_MODE = stringPreferencesKey("download_folder_mode")
        val CUSTOM_FOLDER_URI = stringPreferencesKey("custom_folder_uri")
        val CUSTOM_FOLDER_DISPLAY_NAME = stringPreferencesKey("custom_folder_display_name")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val customUri = prefs[Keys.CUSTOM_FOLDER_URI]?.takeIf { it.isNotBlank() }
        val rawMode = runCatching {
            DownloadFolderMode.valueOf(prefs[Keys.DOWNLOAD_FOLDER_MODE] ?: DownloadFolderMode.DOWNLOAD_SUBFOLDER.name)
        }.getOrDefault(DownloadFolderMode.DOWNLOAD_SUBFOLDER)
        val effectiveMode = if (rawMode == DownloadFolderMode.CUSTOM_TREE && customUri == null) {
            DownloadFolderMode.DOWNLOAD_SUBFOLDER
        } else {
            rawMode
        }
        UserSettings(
            defaultThreads = (prefs[Keys.DEFAULT_THREADS] ?: 8).coerceIn(1, 16),
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 3).coerceIn(1, 5),
            speedLimitBytesPerSec = (prefs[Keys.SPEED_LIMIT_BPS] ?: 0L).coerceAtLeast(0L),
            autoCatchClipboard = prefs[Keys.AUTO_CATCH_CLIPBOARD] ?: true,
            autoSniffBrowserMedia = prefs[Keys.AUTO_SNIFF_MEDIA] ?: true,
            adBlockEnabled = prefs[Keys.AD_BLOCK_ENABLED] ?: true,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            language = runCatching {
                AppLanguage.valueOf(prefs[Keys.LANGUAGE] ?: AppLanguage.VI.name)
            }.getOrDefault(AppLanguage.VI),
            downloadFolderMode = effectiveMode,
            customFolderUri = customUri,
            customFolderDisplayName = prefs[Keys.CUSTOM_FOLDER_DISPLAY_NAME]?.takeIf { it.isNotBlank() }
        )
    }

    suspend fun setDefaultThreads(threads: Int) {
        context.dataStore.edit { it[Keys.DEFAULT_THREADS] = threads.coerceIn(1, 16) }
    }

    suspend fun setMaxConcurrentDownloads(count: Int) {
        context.dataStore.edit { it[Keys.MAX_CONCURRENT] = count.coerceIn(1, 5) }
    }

    suspend fun setSpeedLimitBytesPerSec(bytesPerSec: Long) {
        context.dataStore.edit { it[Keys.SPEED_LIMIT_BPS] = bytesPerSec.coerceAtLeast(0L) }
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

    suspend fun setDownloadFolderMode(mode: DownloadFolderMode) {
        context.dataStore.edit { it[Keys.DOWNLOAD_FOLDER_MODE] = mode.name }
    }

    suspend fun setCustomDownloadFolder(uri: String, displayName: String) {
        context.dataStore.edit {
            it[Keys.DOWNLOAD_FOLDER_MODE] = DownloadFolderMode.CUSTOM_TREE.name
            it[Keys.CUSTOM_FOLDER_URI] = uri
            it[Keys.CUSTOM_FOLDER_DISPLAY_NAME] = displayName
        }
    }
}
