package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.BuildConfig
import com.example.data.preferences.DownloadFolderMode
import com.example.data.preferences.UserSettings
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.AppLanguage
import com.example.ui.theme.EmeraldSpeedBright
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.ThemeMode
import com.example.update.AppUpdater
import com.example.update.UpdateState
import com.example.util.BatteryOptimizationHelper
import com.example.util.FileOpener
import com.example.util.Formatters
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    updateState: UpdateState = UpdateState.Idle,
    onCheckForUpdate: () -> Unit = {},
    onDownloadFolderModeChange: (DownloadFolderMode) -> Unit = {},
    onCustomFolderSelected: (uri: String, displayName: String) -> Unit = { _, _ -> },
    onShowMessage: (String) -> Unit = {},
    onDefaultThreadsChange: (Int) -> Unit,
    onMaxConcurrentChange: (Int) -> Unit,
    onSpeedLimitChange: (Long) -> Unit = {},
    onAutoCatchClipboardChange: (Boolean) -> Unit,
    onAutoSniffMediaChange: (Boolean) -> Unit,
    onAdBlockChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val displayName = FileOpener.formatTreeUriDisplayName(
                uriString = treeUri.toString(),
                internalLabel = strings.storageInternalLabel
            )
            onCustomFolderSelected(treeUri.toString(), displayName.ifBlank { strings.storageModeCustom })
        }
    }

    var isIgnoringBatteryOpt by remember {
        mutableStateOf(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isIgnoringBatteryOpt = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = strings.settingsTitle,
            style = MaterialTheme.typography.headlineSmall
        )

        // Multi-thread Engine Card
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(strings.engineSectionTitle, style = MaterialTheme.typography.titleMedium)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(strings.defaultThreadsPerFile, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "${settings.defaultThreads} ${strings.threadsWord}",
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = settings.defaultThreads.toFloat(),
                    onValueChange = { onDefaultThreadsChange(it.roundToInt()) },
                    valueRange = 1f..16f,
                    steps = 14,
                    modifier = Modifier.testTag("settings_threads_slider")
                )

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(strings.maxConcurrentDownloads, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "${settings.maxConcurrentDownloads} ${strings.filesUnit}",
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..5).forEach { count ->
                        FilterChip(
                            selected = settings.maxConcurrentDownloads == count,
                            onClick = { onMaxConcurrentChange(count) },
                            label = { Text("$count ${strings.filesUnit}") }
                        )
                    }
                }

                HorizontalDivider()

                val limitMb = (settings.speedLimitBytesPerSec / (1024f * 1024f)).coerceIn(0f, 20f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.speedLimitTitle, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = if (settings.speedLimitBytesPerSec <= 0L) {
                            strings.speedLimitUnlimited
                        } else {
                            Formatters.formatSpeed(settings.speedLimitBytesPerSec)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                val speedPresets = listOf(
                    0L to strings.speedLimitUnlimited,
                    512L * 1024L to "512 KB/s",
                    1024L * 1024L to "1 MB/s",
                    2L * 1024L * 1024L to "2 MB/s",
                    5L * 1024L * 1024L to "5 MB/s",
                    10L * 1024L * 1024L to "10 MB/s"
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    speedPresets.forEach { (bps, label) ->
                        FilterChip(
                            selected = settings.speedLimitBytesPerSec == bps,
                            onClick = { onSpeedLimitChange(bps) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("speed_limit_chip_$bps")
                        )
                    }
                }
                Slider(
                    value = limitMb,
                    onValueChange = { mb ->
                        val roundedMb = mb.roundToInt()
                        onSpeedLimitChange(roundedMb * 1024L * 1024L)
                    },
                    valueRange = 0f..20f,
                    steps = 19,
                    modifier = Modifier.testTag("settings_speed_limit_slider")
                )
            }
        }

        // Download Save Location Card
        val currentFolderDisplay = when (settings.downloadFolderMode) {
            DownloadFolderMode.DOWNLOAD_SUBFOLDER -> "${strings.storageInternalLabel}/Downloads/Download"
            DownloadFolderMode.DOWNLOADS_ROOT -> "${strings.storageInternalLabel}/Downloads"
            DownloadFolderMode.CUSTOM_TREE -> settings.customFolderDisplayName
                ?: FileOpener.formatTreeUriDisplayName(settings.customFolderUri, strings.storageInternalLabel)
                .ifBlank { "${strings.storageInternalLabel}/Downloads/Download" }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_storage_card")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(strings.storageSectionTitle, style = MaterialTheme.typography.titleMedium)
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = strings.storageCurrentPathLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = currentFolderDisplay,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Text(
                    text = strings.storageCurrentHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.downloadFolderMode == DownloadFolderMode.DOWNLOAD_SUBFOLDER,
                        onClick = { onDownloadFolderModeChange(DownloadFolderMode.DOWNLOAD_SUBFOLDER) },
                        label = { Text(strings.storageModeSubfolder) },
                        modifier = Modifier.testTag("storage_mode_subfolder_chip")
                    )
                    FilterChip(
                        selected = settings.downloadFolderMode == DownloadFolderMode.DOWNLOADS_ROOT,
                        onClick = { onDownloadFolderModeChange(DownloadFolderMode.DOWNLOADS_ROOT) },
                        label = { Text(strings.storageModeDownloadsRoot) },
                        modifier = Modifier.testTag("storage_mode_downloads_root_chip")
                    )
                    FilterChip(
                        selected = settings.downloadFolderMode == DownloadFolderMode.CUSTOM_TREE,
                        onClick = {
                            if (!settings.customFolderUri.isNullOrBlank()) {
                                onDownloadFolderModeChange(DownloadFolderMode.CUSTOM_TREE)
                            } else {
                                runCatching { folderPickerLauncher.launch(null) }
                            }
                        },
                        label = { Text(strings.storageModeCustom) },
                        modifier = Modifier.testTag("storage_mode_custom_chip")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { runCatching { folderPickerLauncher.launch(null) } },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_pick_folder_button")
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.storagePickFolderBtn, maxLines = 1)
                    }
                    Button(
                        onClick = {
                            val opened = FileOpener.openDownloadFolder(
                                context = context,
                                folderMode = settings.downloadFolderMode,
                                customFolderUri = settings.customFolderUri
                            )
                            if (!opened) {
                                onShowMessage(strings.msgOpenFolderFailed)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_open_folder_button")
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.storageOpenFolderBtn, maxLines = 1)
                    }
                }
            }
        }

        // Link Catching Card
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(strings.linkCatchingSectionTitle, style = MaterialTheme.typography.titleMedium)

                ToggleSettingRow(
                    icon = Icons.Rounded.ContentPaste,
                    title = strings.clipboardSwitchTitle,
                    subtitle = strings.clipboardSwitchSubtitle,
                    checked = settings.autoCatchClipboard,
                    onCheckedChange = onAutoCatchClipboardChange,
                    testTag = "settings_clipboard_switch"
                )

                HorizontalDivider()

                ToggleSettingRow(
                    icon = Icons.Rounded.Radar,
                    title = strings.snifferSwitchTitle,
                    subtitle = strings.snifferSwitchSubtitle,
                    checked = settings.autoSniffBrowserMedia,
                    onCheckedChange = onAutoSniffMediaChange,
                    testTag = "settings_sniffer_switch"
                )

                HorizontalDivider()

                ToggleSettingRow(
                    icon = Icons.Rounded.Shield,
                    title = strings.adBlockSwitchTitle,
                    subtitle = strings.adBlockSwitchSubtitle,
                    checked = settings.adBlockEnabled,
                    onCheckedChange = onAdBlockChange,
                    testTag = "settings_adblock_switch"
                )

                HorizontalDivider()

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = strings.externalBrowserTitle,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = strings.externalBrowserSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    OutlinedButton(
                        onClick = {
                            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Intent(
                                    Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                )
                            } else {
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                )
                            }
                            runCatching { context.startActivity(intent) }.onFailure {
                                val fallback = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                )
                                runCatching { context.startActivity(fallback) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.openDefaultLinkSettings)
                    }
                }
            }
        }

        // Network, Theme (AMOLED) & Language Card
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(strings.networkThemeLangTitle, style = MaterialTheme.typography.titleMedium)

                ToggleSettingRow(
                    icon = Icons.Rounded.Wifi,
                    title = strings.wifiOnlyTitle,
                    subtitle = strings.wifiOnlySubtitle,
                    checked = settings.wifiOnly,
                    onCheckedChange = onWifiOnlyChange,
                    testTag = "settings_wifi_switch"
                )

                HorizontalDivider()

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Palette, contentDescription = null)
                    Text(strings.themeLabel, style = MaterialTheme.typography.titleSmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.SYSTEM,
                        onClick = { onThemeModeChange(ThemeMode.SYSTEM) },
                        label = { Text(strings.themeSystem) }
                    )
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.DARK,
                        onClick = { onThemeModeChange(ThemeMode.DARK) },
                        label = { Text(strings.themeDarkAmoled) },
                        modifier = Modifier.testTag("theme_amoled_chip")
                    )
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.LIGHT,
                        onClick = { onThemeModeChange(ThemeMode.LIGHT) },
                        label = { Text(strings.themeLight) }
                    )
                }

                HorizontalDivider()

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Language, contentDescription = null)
                    Text(strings.languageLabel, style = MaterialTheme.typography.titleSmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.language == AppLanguage.VI,
                        onClick = { onLanguageChange(AppLanguage.VI) },
                        label = { Text(strings.langVietnamese) },
                        modifier = Modifier.testTag("lang_vi_chip")
                    )
                    FilterChip(
                        selected = settings.language == AppLanguage.EN,
                        onClick = { onLanguageChange(AppLanguage.EN) },
                        label = { Text(strings.langEnglish) },
                        modifier = Modifier.testTag("lang_en_chip")
                    )
                }
            }
        }

        // Background Execution & Battery Optimization Exemption Card
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (isIgnoringBatteryOpt) Icons.Rounded.CheckCircle else Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = if (isIgnoringBatteryOpt) EmeraldSpeedBright else AmberWarning
                    )
                    Text(strings.backgroundBatteryTitle, style = MaterialTheme.typography.titleMedium)
                }

                Text(
                    text = if (isIgnoringBatteryOpt) strings.batteryExemptedDesc else strings.batteryRestrictedDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!isIgnoringBatteryOpt) {
                    Button(
                        onClick = { BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_battery_exemption_button")
                    ) {
                        Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.requestBatteryExemptionBtn)
                    }
                } else {
                    OutlinedButton(
                        onClick = { BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = EmeraldSpeedBright)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.batteryExemptedBtn)
                    }
                }
            }
        }

        // App Updates (GitHub Releases) Card
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_update_card")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(strings.updateSectionTitle, style = MaterialTheme.typography.titleMedium)
                }

                Text(
                    text = "${strings.currentVersionPrefix} v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Medium
                )

                Text(
                    text = when (updateState) {
                        is UpdateState.UpToDate -> "${strings.upToDateMsg} (v${updateState.currentVersion})"
                        is UpdateState.Checking -> strings.checkingUpdate
                        else -> strings.updateSourceLabel
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (updateState is UpdateState.UpToDate) {
                        EmeraldSpeedBright
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onCheckForUpdate,
                        enabled = updateState !is UpdateState.Checking && updateState !is UpdateState.Downloading,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_check_update_button")
                    ) {
                        if (updateState is UpdateState.Checking) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.width(18.dp).height(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(strings.checkingUpdate)
                        } else {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(strings.checkForUpdateBtn)
                        }
                    }

                    IconButton(
                        onClick = { AppUpdater.openReleasesPage(context) },
                        modifier = Modifier.testTag("settings_open_releases_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInNew,
                            contentDescription = strings.openReleasesPageBtn
                        )
                    }
                }
            }
        }

        // About & Contact Card
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_about_card")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(strings.aboutSectionTitle, style = MaterialTheme.typography.titleMedium)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = strings.writtenByHoiclub,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Rounded.Email,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = strings.contactInfoLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "hoiclub@gmail.com",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString("hoiclub@gmail.com")) }
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = strings.copyEmailDesc)
                    }

                    OutlinedButton(
                        onClick = {
                            val mailIntent = Intent(Intent.ACTION_SENDTO).apply {
                                data = Uri.parse("mailto:hoiclub@gmail.com")
                                putExtra(Intent.EXTRA_SUBJECT, strings.mailSubject)
                            }
                            runCatching { context.startActivity(mailIntent) }
                        }
                    ) {
                        Text(strings.sendMailBtn)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun ToggleSettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
