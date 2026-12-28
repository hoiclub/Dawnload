package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.DetectedMediaItem
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CobaltBright
import com.example.ui.theme.EmeraldSpeedBright
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.util.Formatters

private enum class MediaSheetFilter {
    ALL, VIDEO, AUDIO
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MediaQualitySheet(
    mediaItems: List<DetectedMediaItem>,
    isExtracting: Boolean = false,
    verifyingCount: Int = 0,
    filteredJunkCount: Int = 0,
    onQuickDownload: (DetectedMediaItem) -> Unit,
    onCustomizeDownload: (DetectedMediaItem) -> Unit,
    onRescanPage: () -> Unit,
    onClearList: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val primaryPlatform = mediaItems.firstOrNull()?.platform?.labelVi ?: "Web"

    var selectedFilter by remember { mutableStateOf(MediaSheetFilter.ALL) }

    val videoCount = remember(mediaItems) { mediaItems.count { !it.isAudioOnly } }
    val audioCount = remember(mediaItems) { mediaItems.count { it.isAudioOnly } }
    val filteredItems = remember(mediaItems, selectedFilter) {
        when (selectedFilter) {
            MediaSheetFilter.ALL -> mediaItems
            MediaSheetFilter.VIDEO -> mediaItems.filter { !it.isAudioOnly }
            MediaSheetFilter.AUDIO -> mediaItems.filter { it.isAudioOnly }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = EmeraldSpeedBright.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = primaryPlatform,
                                style = MaterialTheme.typography.labelMedium,
                                color = EmeraldSpeedBright,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Text(
                            text = "${mediaItems.size} ${strings.optionsWord}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = strings.chooseQualityTitle,
                        style = MaterialTheme.typography.headlineSmall
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = strings.closeDesc)
                }
            }

            if (verifyingCount > 0 || filteredJunkCount > 0) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (verifyingCount > 0) {
                        Surface(
                            color = CobaltBright.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("media_verifying_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = CobaltBright,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = String.format(strings.verifyingMediaStatus, verifyingCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CobaltBright
                                )
                            }
                        }
                    }
                    if (filteredJunkCount > 0) {
                        Surface(
                            color = AmberWarning.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("media_filtered_junk_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = null,
                                    tint = AmberWarning,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = String.format(strings.filteredJunkBadge, filteredJunkCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AmberWarning
                                )
                            }
                        }
                    }
                }
            }

            if (mediaItems.isNotEmpty() && (videoCount > 0 || audioCount > 0)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = selectedFilter == MediaSheetFilter.ALL,
                        onClick = { selectedFilter = MediaSheetFilter.ALL },
                        label = { Text("${strings.filterMediaAll} (${mediaItems.size})") },
                        modifier = Modifier.testTag("media_filter_all")
                    )
                    if (videoCount > 0) {
                        FilterChip(
                            selected = selectedFilter == MediaSheetFilter.VIDEO,
                            onClick = { selectedFilter = MediaSheetFilter.VIDEO },
                            label = { Text("${strings.filterMediaVideo} ($videoCount)") },
                            leadingIcon = {
                                Icon(Icons.Rounded.HighQuality, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.testTag("media_filter_video")
                        )
                    }
                    if (audioCount > 0) {
                        FilterChip(
                            selected = selectedFilter == MediaSheetFilter.AUDIO,
                            onClick = { selectedFilter = MediaSheetFilter.AUDIO },
                            label = { Text("${strings.filterMediaAudio} ($audioCount)") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Audiotrack, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.testTag("media_filter_audio")
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onRescanPage) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.rescanPage)
                }
                if (mediaItems.isNotEmpty()) {
                    TextButton(onClick = onClearList) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.clearList)
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isExtracting || verifyingCount > 0) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                            Text(
                                text = if (verifyingCount > 0) {
                                    String.format(strings.verifyingMediaStatus, verifyingCount)
                                } else {
                                    strings.msgYoutubeExtracting
                                },
                                style = MaterialTheme.typography.titleSmall
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Radar,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = strings.noMediaDetectedTitle,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = strings.noMediaDetectedHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.height(400.dp)
                ) {
                    items(filteredItems, key = { it.uniqueKey }) { item ->
                        MediaQualityRow(
                            item = item,
                            onQuickDownload = {
                                onQuickDownload(item)
                                onDismiss()
                            },
                            onCustomizeDownload = {
                                onDismiss()
                                onCustomizeDownload(item)
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaQualityRow(
    item: DetectedMediaItem,
    onQuickDownload: () -> Unit,
    onCustomizeDownload: () -> Unit
) {
    val strings = LocalAppStrings.current
    val badgeColor: Color = when {
        item.isAudioOnly -> AmberWarning
        item.resolutionHeight >= 1080 -> EmeraldSpeedBright
        item.resolutionHeight >= 720 -> CobaltBright
        else -> MaterialTheme.colorScheme.secondary
    }

    val qualityValue = buildString {
        append(item.qualityLabel)
        append(" • ")
        append(item.format)
        if (item.isHls && !item.extractAudioFromVideo) append(" (HLS)")
        else if (item.isDash && !item.extractAudioFromVideo) append(" (DASH)")
    }
    val durationValue = if (item.durationSeconds > 0L) {
        Formatters.formatDuration(item.durationSeconds)
    } else {
        strings.unknownShort
    }
    val sizeValue = when {
        item.contentLength > 0L && item.isEstimatedSize -> "~${Formatters.formatBytes(item.contentLength)}"
        item.contentLength > 0L -> Formatters.formatBytes(item.contentLength)
        else -> strings.unknownShort
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = if (item.isAudioOnly) BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)) else null,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (item.isAudioOnly) "media_audio_only_item" else "media_quality_item")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .width(78.dp)
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = if (item.isAudioOnly) Icons.Rounded.Audiotrack else Icons.Rounded.HighQuality,
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (item.extractAudioFromVideo) strings.audioOnlyLabel else item.qualityLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${strings.suggestedFileLabel}: ${item.suggestedFileName}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.extractAudioFromVideo) {
                        Text(
                            text = strings.audioOnlyCardHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberWarning
                        )
                    }
                }

                FilledTonalIconButton(onClick = onCustomizeDownload) {
                    Icon(Icons.Rounded.Tune, contentDescription = strings.customizeThreadsDesc)
                }

                Button(
                    onClick = onQuickDownload,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(strings.downloadShort)
                }
            }

            // Explicit metadata row beside every option: Quality, Bitrate, Duration, File Size, MP4 output, Context
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MetadataPill(
                    icon = if (item.isAudioOnly) Icons.Rounded.Audiotrack else Icons.Rounded.HighQuality,
                    label = strings.qualityLabelTitle,
                    value = qualityValue,
                    accent = badgeColor
                )
                if (item.bitrateBps > 0L) {
                    val bitrateText = if (item.bitrateBps >= 1_000_000L) {
                        String.format(java.util.Locale.US, "%.1f Mbps", item.bitrateBps / 1_000_000.0)
                    } else {
                        "${item.bitrateBps / 1000L} kbps"
                    }
                    MetadataPill(
                        icon = Icons.Rounded.Speed,
                        label = strings.bitrateLabelTitle,
                        value = bitrateText,
                        accent = CobaltBright
                    )
                }
                MetadataPill(
                    icon = Icons.Rounded.Schedule,
                    label = strings.durationLabel,
                    value = durationValue,
                    accent = MaterialTheme.colorScheme.tertiary
                )
                MetadataPill(
                    icon = Icons.Rounded.SdStorage,
                    label = strings.sizeLabelTitle,
                    value = sizeValue,
                    accent = MaterialTheme.colorScheme.primary
                )
                if (!item.isAudioOnly && item.suggestedFileName.endsWith(".mp4", ignoreCase = true)) {
                    Surface(
                        color = EmeraldSpeedBright.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Movie,
                                contentDescription = null,
                                tint = EmeraldSpeedBright,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = strings.mp4OutputBadge,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = EmeraldSpeedBright
                            )
                        }
                    }
                }
                if (item.isVerifiedStream) {
                    Surface(
                        color = EmeraldSpeedBright.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Verified,
                                contentDescription = null,
                                tint = EmeraldSpeedBright,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = strings.verifiedMediaBadge,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = EmeraldSpeedBright
                            )
                        }
                    }
                }
                if (item.isEncryptedAes128) {
                    Surface(
                        color = AmberWarning.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = AmberWarning,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = strings.encryptedAes128Badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberWarning
                            )
                        }
                    }
                }
                if (item.hasUnsupportedDrm) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = strings.drmUnsupportedBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
                if (item.isShortClip) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = strings.shortClipBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                item.contextBadges.forEach { badge ->
                    Surface(
                        color = CobaltBright.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = CobaltBright,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = CobaltBright
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataPill(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = "$label:",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
