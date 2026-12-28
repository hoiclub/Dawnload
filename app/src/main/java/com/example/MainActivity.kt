package com.example

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.AddDownloadSheet
import com.example.ui.components.DownloadDetailSheet
import com.example.ui.components.IncomingLinkChooserSheet
import com.example.ui.components.MediaQualitySheet
import com.example.ui.components.ReplaceLinkDialog
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.DownloadManagerTheme
import com.example.ui.theme.LocalAppStrings
import com.example.ui.viewmodel.DownloadViewModel
import com.example.ui.viewmodel.LinkSource
import com.example.util.BatteryOptimizationHelper
import com.example.util.FileOpener
import com.example.util.UrlExtractor

private const val ROUTE_DOWNLOADS = "downloads"
private const val ROUTE_BROWSER = "browser"
private const val ROUTE_SETTINGS = "settings"

private data class NavDestination(
    val route: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

class MainActivity : ComponentActivity() {

    private val viewModel: DownloadViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            DownloadManagerTheme(
                themeMode = settings.themeMode,
                language = settings.language
            ) {
                DownloadAppRoot(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            checkClipboardForLink()
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val url = UrlExtractor.extractUrlFromIntent(intent) ?: return
        viewModel.onExternalLinkReceived(url)
    }

    private fun checkClipboardForLink() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        if (!cm.hasPrimaryClip()) return
        val item = cm.primaryClip?.getItemAt(0) ?: return
        val text = item.coerceToText(this)?.toString()
        viewModel.onClipboardTextChecked(text)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadAppRoot(viewModel: DownloadViewModel) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    var currentRoute by rememberSaveable { mutableStateOf(ROUTE_DOWNLOADS) }
    var hasMountedBrowser by rememberSaveable { mutableStateOf(false) }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val browserHistory by viewModel.browserHistory.collectAsStateWithLifecycle()
    val detectedMedia by viewModel.detectedMedia.collectAsStateWithLifecycle()
    val addDraft by viewModel.addDownloadDraft.collectAsStateWithLifecycle()
    val incomingPrompt by viewModel.incomingLinkPrompt.collectAsStateWithLifecycle()
    val pendingBrowserUrl by viewModel.pendingBrowserUrl.collectAsStateWithLifecycle()
    val selectedTaskId by viewModel.selectedTaskId.collectAsStateWithLifecycle()
    val clipboardCandidate by viewModel.clipboardCandidateUrl.collectAsStateWithLifecycle()
    val standaloneQualityItems by viewModel.standaloneQualityItems.collectAsStateWithLifecycle()
    val isExtractingMedia by viewModel.isExtractingMedia.collectAsStateWithLifecycle()
    val verifyingMediaCount by viewModel.verifyingMediaCount.collectAsStateWithLifecycle()
    val rejectedJunkCount by viewModel.rejectedJunkCount.collectAsStateWithLifecycle()
    val replaceLinkTask by viewModel.replaceLinkTargetTask.collectAsStateWithLifecycle()
    val browserRecaptureTask by viewModel.browserRecaptureTask.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    var askedNotificationPermission by rememberSaveable { mutableStateOf(false) }
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { }
    )
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedNotificationPermission) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                askedNotificationPermission = true
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    var askedBatteryOpt by rememberSaveable { mutableStateOf(false) }
    var showBatteryOptDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState.activeCount) {
        if (uiState.activeCount > 0 && !askedBatteryOpt) {
            if (!BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)) {
                askedBatteryOpt = true
                showBatteryOptDialog = true
            }
        }
    }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    fun navigateTab(route: String) {
        if (route == ROUTE_BROWSER) {
            hasMountedBrowser = true
        }
        currentRoute = route
    }

    LaunchedEffect(pendingBrowserUrl) {
        if (!pendingBrowserUrl.isNullOrBlank()) {
            hasMountedBrowser = true
            if (currentRoute != ROUTE_BROWSER) {
                currentRoute = ROUTE_BROWSER
            }
        }
    }

    BackHandler(enabled = currentRoute != ROUTE_DOWNLOADS) {
        currentRoute = ROUTE_DOWNLOADS
    }

    val destinations = remember {
        listOf(
            NavDestination(
                route = ROUTE_DOWNLOADS,
                selectedIcon = Icons.Rounded.Download,
                unselectedIcon = Icons.Outlined.Download
            ),
            NavDestination(
                route = ROUTE_BROWSER,
                selectedIcon = Icons.Rounded.Language,
                unselectedIcon = Icons.Outlined.Language
            ),
            NavDestination(
                route = ROUTE_SETTINGS,
                selectedIcon = Icons.Rounded.Settings,
                unselectedIcon = Icons.Outlined.Settings
            )
        )
    }

    fun labelForRoute(route: String): String = when (route) {
        ROUTE_DOWNLOADS -> strings.navDownloads
        ROUTE_BROWSER -> strings.navBrowser
        ROUTE_SETTINGS -> strings.navSettings
        else -> ""
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    destinations.forEach { dest ->
                        val selected = currentRoute == dest.route
                        val label = labelForRoute(dest.route)
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTab(dest.route) },
                            icon = {
                                NavTabIcon(
                                    dest = dest,
                                    label = label,
                                    selected = selected,
                                    activeCount = uiState.activeCount
                                )
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    if (currentRoute != ROUTE_BROWSER) {
                        TopAppBar(
                            title = {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleLarge
                                )
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background
                            )
                        )
                    }
                },
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                floatingActionButton = {
                    if (currentRoute == ROUTE_DOWNLOADS) {
                        FloatingActionButton(
                            onClick = { viewModel.openAddDownloadSheet() },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.testTag("add_download_fab")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = strings.addLinkFabDesc)
                        }
                    }
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            destinations.forEach { dest ->
                                val selected = currentRoute == dest.route
                                val label = labelForRoute(dest.route)
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTab(dest.route) },
                                    icon = {
                                        NavTabIcon(
                                            dest = dest,
                                            label = label,
                                            selected = selected,
                                            activeCount = uiState.activeCount
                                        )
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("nav_${dest.route}")
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    // Keep BrowserScreen mounted once opened so switching tabs never exits or reloads the current page
                    if (hasMountedBrowser) {
                        BrowserScreen(
                            isActiveTab = currentRoute == ROUTE_BROWSER,
                            pendingUrl = pendingBrowserUrl,
                            onPendingUrlConsumed = viewModel::consumePendingBrowserUrl,
                            bookmarks = bookmarks,
                            history = browserHistory,
                            detectedMedia = detectedMedia,
                            isExtractingMedia = isExtractingMedia,
                            verifyingMediaCount = verifyingMediaCount,
                            filteredJunkCount = rejectedJunkCount,
                            autoSniffEnabled = uiState.settings.autoSniffBrowserMedia,
                            adBlockEnabled = uiState.settings.adBlockEnabled,
                            recaptureTargetTask = browserRecaptureTask,
                            onCancelRecapture = viewModel::cancelBrowserRecapture,
                            onRecaptureMediaSelected = { item ->
                                viewModel.completeBrowserRecaptureWithMedia(item)
                                navigateTab(ROUTE_DOWNLOADS)
                            },
                            onToggleAdBlock = viewModel::setAdBlockEnabled,
                            onRecordHistory = viewModel::recordBrowserHistory,
                            onDeleteHistoryEntry = viewModel::deleteHistoryEntry,
                            onClearHistory = viewModel::clearBrowserHistory,
                            onInterceptDownload = { url, fileName, mime, len, ua, referer, cookie, customHeadersJson ->
                                viewModel.openAddDownloadSheet(
                                    initialUrl = url,
                                    source = LinkSource.INTERNAL_BROWSER,
                                    suggestedFileName = fileName,
                                    suggestedMimeType = mime,
                                    suggestedLength = len,
                                    userAgent = ua,
                                    referer = referer,
                                    cookie = cookie,
                                    customHeadersJson = customHeadersJson
                                )
                            },
                            onMediaDetected = viewModel::recordDetectedMedia,
                            onNetworkMediaSniffed = viewModel::recordSniffedNetworkMedia,
                            onQuickDownloadMedia = viewModel::quickStartMediaDownload,
                            onCustomizeDownloadMedia = viewModel::openAddSheetForMedia,
                            onClearDetectedMedia = viewModel::clearDetectedMedia,
                            onBrowserUrlChanged = viewModel::onBrowserUrlChanged,
                            onForceRescanUrl = viewModel::forceRescanBrowserUrl,
                            onAddBookmark = viewModel::addBookmark,
                            onDeleteBookmark = viewModel::deleteBookmark,
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(if (currentRoute == ROUTE_BROWSER) 2f else 0f)
                        )
                    }

                    if (currentRoute == ROUTE_DOWNLOADS) {
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(1f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                        ) {
                            DownloadsScreen(
                                uiState = uiState,
                                clipboardCandidateUrl = clipboardCandidate,
                                onAcceptClipboard = viewModel::acceptClipboardCandidate,
                                onDismissClipboard = viewModel::dismissClipboardCandidate,
                                onFilterSelected = viewModel::setFilter,
                                onSortSelected = viewModel::setSortOrder,
                                onCategorySelected = viewModel::setCategory,
                                onSearchQueryChange = viewModel::setSearchQuery,
                                onPauseTask = viewModel::pauseTask,
                                onResumeTask = viewModel::resumeTask,
                                onPauseAll = viewModel::pauseAll,
                                onResumeAll = viewModel::resumeAll,
                                onClearCompleted = viewModel::clearCompleted,
                                onTaskClick = { viewModel.selectTaskDetail(it) },
                                onOpenFile = { task ->
                                    val opened = FileOpener.openFile(
                                        context,
                                        task.localFilePath,
                                        task.publicUri,
                                        task.mimeType
                                    )
                                    if (!opened) {
                                        viewModel.selectTaskDetail(task.id)
                                    }
                                },
                                onRefreshTaskLink = viewModel::refreshTaskLink,
                                onReplaceTaskLink = viewModel::openReplaceLinkDialog,
                                onAddClick = { viewModel.openAddDownloadSheet() },
                                onOpenBrowserTab = { navigateTab(ROUTE_BROWSER) }
                            )
                        }
                    } else if (currentRoute == ROUTE_SETTINGS) {
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(1f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                        ) {
                            SettingsScreen(
                                settings = uiState.settings,
                                updateState = updateState,
                                onCheckForUpdate = viewModel::checkForAppUpdate,
                                onDownloadFolderModeChange = viewModel::setDownloadFolderMode,
                                onCustomFolderSelected = viewModel::setCustomDownloadFolder,
                                onShowMessage = viewModel::showMessage,
                                onDefaultThreadsChange = viewModel::setDefaultThreads,
                                onMaxConcurrentChange = viewModel::setMaxConcurrentDownloads,
                                onSpeedLimitChange = viewModel::setSpeedLimitBytesPerSec,
                                onAutoCatchClipboardChange = viewModel::setAutoCatchClipboard,
                                onAutoSniffMediaChange = viewModel::setAutoSniffBrowserMedia,
                                onAdBlockChange = viewModel::setAdBlockEnabled,
                                onWifiOnlyChange = viewModel::setWifiOnly,
                                onThemeModeChange = viewModel::setThemeMode,
                                onLanguageChange = viewModel::setLanguage
                            )
                        }
                    }
                }
            }
        }
    }

    com.example.ui.components.UpdateDialog(
        state = updateState,
        onStartDownload = viewModel::downloadAppUpdate,
        onInstallApk = viewModel::installUpdateApk,
        onOpenReleasesPage = { url -> com.example.update.AppUpdater.openReleasesPage(context, url) },
        onRetryCheck = viewModel::checkForAppUpdate,
        onDismiss = viewModel::dismissUpdateDialog
    )

    incomingPrompt?.let { prompt ->
        IncomingLinkChooserSheet(
            prompt = prompt,
            onOpenInBrowser = {
                viewModel.chooseIncomingOpenInBrowser()
                navigateTab(ROUTE_BROWSER)
            },
            onDirectDownload = viewModel::chooseIncomingDirectDownload,
            onDismiss = viewModel::dismissIncomingLinkPrompt
        )
    }

    addDraft?.let { draft ->
        AddDownloadSheet(
            draft = draft,
            onUrlChange = viewModel::updateDraftUrl,
            onFileNameChange = viewModel::updateDraftFileName,
            onThreadCountChange = viewModel::updateDraftThreadCount,
            onProbeClick = viewModel::triggerDraftProbe,
            onStartDownload = viewModel::confirmStartDownload,
            onDismiss = viewModel::dismissAddDownloadSheet
        )
    }

    standaloneQualityItems?.let { items ->
        MediaQualitySheet(
            mediaItems = items,
            isExtracting = isExtractingMedia,
            onQuickDownload = { item ->
                viewModel.quickStartMediaDownload(item)
                viewModel.dismissStandaloneQualitySheet()
            },
            onCustomizeDownload = { item ->
                viewModel.dismissStandaloneQualitySheet()
                viewModel.openAddSheetForMedia(item)
            },
            onRescanPage = viewModel::rescanStandaloneYouTube,
            onClearList = viewModel::dismissStandaloneQualitySheet,
            onDismiss = viewModel::dismissStandaloneQualitySheet
        )
    }

    val selectedItem = selectedTaskId?.let { id ->
        uiState.items.firstOrNull { it.task.id == id }
    }
    if (selectedItem != null) {
        DownloadDetailSheet(
            item = selectedItem,
            telemetry = uiState.liveTelemetry[selectedItem.task.id],
            onPause = viewModel::pauseTask,
            onResume = viewModel::resumeTask,
            onOpen = { task ->
                FileOpener.openFile(context, task.localFilePath, task.publicUri, task.mimeType)
            },
            onShare = { task ->
                FileOpener.shareFile(context, task.localFilePath, task.publicUri, task.mimeType)
            },
            onRefreshLink = viewModel::refreshTaskLink,
            onReplaceLink = viewModel::openReplaceLinkDialog,
            onRename = viewModel::renameTask,
            onDelete = { task, deleteFile ->
                viewModel.deleteTask(task, deleteFile)
            },
            onDismiss = { viewModel.selectTaskDetail(null) }
        )
    }

    replaceLinkTask?.let { targetTask ->
        ReplaceLinkDialog(
            task = targetTask,
            onRefreshAuto = viewModel::refreshTaskLink,
            onConfirmReplace = viewModel::confirmReplaceLink,
            onOpenSourcePageCapture = { task ->
                viewModel.startBrowserRecaptureForTask(task)
                navigateTab(ROUTE_BROWSER)
            },
            onDismiss = viewModel::dismissReplaceLinkDialog
        )
    }

    if (showBatteryOptDialog) {
        AlertDialog(
            onDismissRequest = { showBatteryOptDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.BatteryChargingFull,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(strings.batteryDialogTitle) },
            text = { Text(strings.batteryDialogBody) },
            confirmButton = {
                Button(
                    onClick = {
                        showBatteryOptDialog = false
                        BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context)
                    }
                ) {
                    Text(strings.allowNow)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatteryOptDialog = false }) {
                    Text(strings.laterBtn)
                }
            }
        )
    }
}

@Composable
private fun NavTabIcon(
    dest: NavDestination,
    label: String,
    selected: Boolean,
    activeCount: Int
) {
    val icon = if (selected) dest.selectedIcon else dest.unselectedIcon
    if (dest.route == ROUTE_DOWNLOADS && activeCount > 0) {
        BadgedBox(
            badge = {
                Badge { Text("$activeCount") }
            }
        ) {
            Icon(icon, contentDescription = label)
        }
    } else {
        Icon(icon, contentDescription = label)
    }
}
