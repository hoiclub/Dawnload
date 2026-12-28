package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadWithSegments
import com.example.data.model.DownloadStatus
import com.example.data.model.FileCategory
import com.example.engine.LiveTaskTelemetry
import com.example.ui.components.FileCategoryBadge
import com.example.ui.components.SegmentedThreadProgressBar
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CobaltBright
import com.example.ui.theme.EmeraldSpeedBright
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.ui.viewmodel.DownloadFilter
import com.example.ui.viewmodel.DownloadSort
import com.example.ui.viewmodel.DownloadsUiState
import com.example.util.Formatters

@Composable
fun DownloadsScreen(
    uiState: DownloadsUiState,
    clipboardCandidateUrl: String?,
    onAcceptClipboard: () -> Unit,
    onDismissClipboard: () -> Unit,
    onFilterSelected: (DownloadFilter) -> Unit,
    onSortSelected: (DownloadSort) -> Unit,
    onCategorySelected: (FileCategory) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onPauseTask: (Long) -> Unit,
    onResumeTask: (Long) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onClearCompleted: () -> Unit,
    onTaskClick: (Long) -> Unit,
    onOpenFile: (DownloadEntity) -> Unit,
    onRefreshTaskLink: (Long) -> Unit,
    onReplaceTaskLink: (DownloadEntity) -> Unit,
    onAddClick: () -> Unit,
    onOpenBrowserTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    var showSearch by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxSize()
    ) {
        TelemetryHeaderCard(
            totalSpeedBytesPerSec = uiState.totalSpeedBytesPerSec,
            speedLimitBytesPerSec = uiState.settings.speedLimitBytesPerSec,
            activeCount = uiState.activeCount,
            completedCount = uiState.completedCount,
            defaultThreads = uiState.settings.defaultThreads,
            showSearch = showSearch,
            onToggleSearch = { showSearch = !showSearch },
            onPauseAll = onPauseAll,
            onResumeAll = onResumeAll,
            onClearCompleted = onClearCompleted
        )

        AnimatedVisibility(visible = showSearch) {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text(strings.searchHint) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = strings.clearSearchDesc)
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        AnimatedVisibility(visible = !clipboardCandidateUrl.isNullOrBlank()) {
            if (!clipboardCandidateUrl.isNullOrBlank()) {
                ClipboardDetectedBanner(
                    url = clipboardCandidateUrl,
                    onDownload = onAcceptClipboard,
                    onDismiss = onDismissClipboard
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                Box {
                    val sortText = when (uiState.selectedSort) {
                        DownloadSort.NEWEST -> strings.sortNewest
                        DownloadSort.STATUS -> strings.sortStatus
                        DownloadSort.NAME -> strings.sortName
                        DownloadSort.SIZE -> strings.sortSize
                    }
                    AssistChip(
                        onClick = { showSortMenu = true },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Sort,
                                contentDescription = strings.sortLabel,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(sortText) },
                        modifier = Modifier.testTag("sort_menu_button")
                    )
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false }
                    ) {
                        DownloadSort.entries.forEach { sortOption ->
                            val itemLabel = when (sortOption) {
                                DownloadSort.NEWEST -> strings.sortNewest
                                DownloadSort.STATUS -> strings.sortStatus
                                DownloadSort.NAME -> strings.sortName
                                DownloadSort.SIZE -> strings.sortSize
                            }
                            DropdownMenuItem(
                                text = { Text(itemLabel) },
                                trailingIcon = if (uiState.selectedSort == sortOption) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                } else null,
                                onClick = {
                                    showSortMenu = false
                                    onSortSelected(sortOption)
                                }
                            )
                        }
                    }
                }
            }
            items(DownloadFilter.entries) { filter ->
                val label = when (filter) {
                    DownloadFilter.ALL -> strings.filterAll
                    DownloadFilter.ACTIVE -> strings.filterActive
                    DownloadFilter.PAUSED -> strings.filterPaused
                    DownloadFilter.COMPLETED -> strings.filterCompleted
                    DownloadFilter.FAILED -> strings.filterFailed
                }
                FilterChip(
                    selected = uiState.selectedFilter == filter,
                    onClick = { onFilterSelected(filter) },
                    label = { Text(label) }
                )
            }
            items(
                listOf(
                    FileCategory.VIDEO,
                    FileCategory.ARCHIVE,
                    FileCategory.APK,
                    FileCategory.DOCUMENT,
                    FileCategory.AUDIO
                )
            ) { cat ->
                val label = when (cat) {
                    FileCategory.VIDEO -> strings.catVideo
                    FileCategory.ARCHIVE -> strings.catArchive
                    FileCategory.APK -> strings.catApk
                    FileCategory.DOCUMENT -> strings.catDocument
                    FileCategory.AUDIO -> strings.catAudio
                    FileCategory.IMAGE -> strings.catImage
                    FileCategory.OTHER -> strings.catOther
                    FileCategory.ALL -> strings.catAll
                }
                FilterChip(
                    selected = uiState.selectedCategory == cat,
                    onClick = {
                        onCategorySelected(
                            if (uiState.selectedCategory == cat) FileCategory.ALL else cat
                        )
                    },
                    label = { Text(label) }
                )
            }
        }

        if (uiState.items.isEmpty()) {
            EmptyDownloadsState(
                onAddClick = onAddClick,
                onOpenBrowserTab = onOpenBrowserTab,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(
                    items = uiState.items,
                    key = { it.task.id }
                ) { item ->
                    val telemetry = uiState.liveTelemetry[item.task.id]
                    DownloadTaskCard(
                        item = item,
                        telemetry = telemetry,
                        onClick = { onTaskClick(item.task.id) },
                        onPause = { onPauseTask(item.task.id) },
                        onResume = { onResumeTask(item.task.id) },
                        onOpen = { onOpenFile(item.task) },
                        onRefreshLink = { onRefreshTaskLink(item.task.id) },
                        onReplaceLink = { onReplaceTaskLink(item.task) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryHeaderCard(
    totalSpeedBytesPerSec: Long,
    speedLimitBytesPerSec: Long,
    activeCount: Int,
    completedCount: Int,
    defaultThreads: Int,
    showSearch: Boolean,
    onToggleSearch: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onClearCompleted: () -> Unit
) {
    val strings = LocalAppStrings.current
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        tonalElevation = 3.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .background(gradient)
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            color = EmeraldSpeedBright.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = null,
                                tint = EmeraldSpeedBright,
                                modifier = Modifier
                                    .padding(8.dp)
                                    .size(22.dp)
                            )
                        }
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = Formatters.formatSpeed(totalSpeedBytesPerSec),
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                )
                                if (speedLimitBytesPerSec > 0L) {
                                    Surface(
                                        color = AmberWarning.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "${strings.speedLimitActiveBadge}: ${Formatters.formatSpeed(speedLimitBytesPerSec)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            color = AmberWarning,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "$activeCount ${strings.activeRunning} • $completedCount ${strings.completedCountLabel} • $defaultThreads ${strings.defaultThreadsShort}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(
                        onClick = onToggleSearch,
                        modifier = Modifier.testTag("search_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = strings.searchDesc
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (activeCount > 0) {
                        FilledTonalButton(
                            onClick = onPauseAll,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("pause_all_button")
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.pauseAll, style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onResumeAll,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("resume_all_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.resumeAll, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (completedCount > 0) {
                        TextButton(onClick = onClearCompleted) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(strings.clearCompleted, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipboardDetectedBanner(
    url: String,
    onDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentPasteGo,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.clipboardDetectedTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = onDownload,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(strings.downloadShort)
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = strings.dismissDesc)
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(
    item: DownloadWithSegments,
    telemetry: LiveTaskTelemetry?,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpen: () -> Unit,
    onRefreshLink: () -> Unit,
    onReplaceLink: () -> Unit
) {
    val strings = LocalAppStrings.current
    val task = item.task
    val segments = item.segments.sortedBy { it.segmentIndex }
    val downloaded = telemetry?.downloadedBytes ?: task.downloadedBytes
    val speed = telemetry?.speedBytesPerSec ?: task.speedBytesPerSec
    val remaining = if (task.totalBytes > 0) (task.totalBytes - downloaded).coerceAtLeast(0L) else -1L
    val percent = if (task.totalBytes > 0) ((downloaded * 100L) / task.totalBytes).toInt().coerceIn(0, 100) else 0

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("download_task_card_${task.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FileCategoryBadge(category = task.category)

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = task.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val threadCount = if (segments.size > 1) segments.size else if (task.supportsRanges) task.threadCount else 1
                        Surface(
                            color = if (threadCount > 1) EmeraldSpeedBright.copy(alpha = 0.14f) else CobaltBright.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = if (threadCount > 1) EmeraldSpeedBright else CobaltBright,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "$threadCount ${strings.threadsWord}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (threadCount > 1) EmeraldSpeedBright else CobaltBright
                                )
                            }
                        }
                        Text(
                            text = if (task.totalBytes > 0) {
                                "${Formatters.formatBytes(downloaded)} / ${Formatters.formatBytes(task.totalBytes)}"
                            } else {
                                Formatters.formatBytes(downloaded)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                when (task.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.CONNECTING, DownloadStatus.QUEUED -> {
                        FilledTonalIconButton(onClick = onPause) {
                            Icon(Icons.Rounded.Pause, contentDescription = strings.pauseDesc)
                        }
                    }
                    DownloadStatus.PAUSED -> {
                        FilledTonalIconButton(onClick = onResume) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = strings.resumeDesc)
                        }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
                        FilledTonalIconButton(onClick = onResume) {
                            Icon(Icons.Rounded.Refresh, contentDescription = strings.retryDesc)
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        FilledTonalIconButton(onClick = onOpen) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = strings.openFileDesc)
                        }
                    }
                }
            }

            SegmentedThreadProgressBar(
                segments = segments,
                liveSegmentDownloaded = telemetry?.segmentDownloaded,
                totalBytes = task.totalBytes,
                overallDownloadedBytes = downloaded,
                status = task.status
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (task.status) {
                    DownloadStatus.DOWNLOADING -> {
                        Text(
                            text = "${Formatters.formatSpeed(speed)} • ${strings.etaRemainingPrefix} ${Formatters.formatEta(remaining, speed)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    DownloadStatus.CONNECTING -> {
                        Text(
                            text = strings.statusConnecting,
                            style = MaterialTheme.typography.labelSmall,
                            color = CobaltBright
                        )
                    }
                    DownloadStatus.QUEUED -> {
                        Text(
                            text = strings.statusQueued,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DownloadStatus.PAUSED -> {
                        Text(
                            text = strings.statusPausedHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberWarning
                        )
                    }
                    DownloadStatus.COMPLETED -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = EmeraldSpeedBright,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = strings.statusCompletedSaved,
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldSpeedBright
                            )
                        }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = task.errorMessage ?: strings.statusFailed,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (task.totalBytes > 0) {
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (task.status == DownloadStatus.FAILED || task.status == DownloadStatus.CANCELED ||
                (task.status == DownloadStatus.PAUSED && !task.errorMessage.isNullOrBlank())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRefreshLink,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("task_refresh_link_${task.id}")
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.refreshLinkBtn, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onReplaceLink,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("task_replace_link_${task.id}")
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.replaceLinkBtn, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyDownloadsState(
    onAddClick: () -> Unit,
    onOpenBrowserTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_empty_downloads_1795324314153),
            contentDescription = strings.emptyTitle,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(175.dp)
                .clip(RoundedCornerShape(22.dp))
        )
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = strings.emptyTitle,
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = strings.emptySubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(20.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = onAddClick,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(strings.enterLink)
            }
            OutlinedButton(
                onClick = onOpenBrowserTab,
                modifier = Modifier
                    .weight(1.2f)
                    .height(48.dp)
            ) {
                Icon(Icons.Rounded.Language, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(strings.openBrowser)
            }
        }
    }
}
