package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.local.DownloadSegmentEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.FileCategory
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CobaltBright
import com.example.ui.theme.CyanTelemetry
import com.example.ui.theme.EmeraldSpeedBright

@Composable
fun SegmentedThreadProgressBar(
    segments: List<DownloadSegmentEntity>,
    liveSegmentDownloaded: List<Long>?,
    totalBytes: Long,
    overallDownloadedBytes: Long,
    status: DownloadStatus,
    modifier: Modifier = Modifier
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val primaryFill = when (status) {
        DownloadStatus.COMPLETED -> EmeraldSpeedBright
        DownloadStatus.FAILED, DownloadStatus.CANCELED -> MaterialTheme.colorScheme.error
        DownloadStatus.PAUSED -> AmberWarning
        else -> MaterialTheme.colorScheme.primary
    }
    val secondaryFill = when (status) {
        DownloadStatus.COMPLETED -> EmeraldSpeedBright
        DownloadStatus.FAILED, DownloadStatus.CANCELED -> MaterialTheme.colorScheme.error
        DownloadStatus.PAUSED -> AmberWarning.copy(alpha = 0.8f)
        else -> CobaltBright
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(9.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(trackColor)
    ) {
        val w = size.width
        val h = size.height
        if (segments.size > 1 && totalBytes > 0L) {
            val gap = 2.dp.toPx()
            val totalGaps = gap * (segments.size - 1)
            val laneWidth = ((w - totalGaps) / segments.size).coerceAtLeast(2f)

            segments.forEachIndexed { index, seg ->
                val laneX = index * (laneWidth + gap)
                // Draw faint lane background separator
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(laneX, 0f),
                    size = Size(laneWidth, h),
                    cornerRadius = CornerRadius(3f, 3f)
                )
                val segTotal = seg.totalSegmentBytes.coerceAtLeast(1L)
                val segDownloaded = liveSegmentDownloaded?.getOrNull(index) ?: seg.downloadedBytes
                val ratio = (segDownloaded.toFloat() / segTotal.toFloat()).coerceIn(0f, 1f)
                if (ratio > 0f) {
                    val color = if (index % 2 == 0) primaryFill else secondaryFill
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(laneX, 0f),
                        size = Size(laneWidth * ratio, h),
                        cornerRadius = CornerRadius(3f, 3f)
                    )
                }
            }
        } else if (totalBytes > 0L) {
            val ratio = (overallDownloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            if (ratio > 0f) {
                drawRoundRect(
                    color = primaryFill,
                    topLeft = Offset.Zero,
                    size = Size(w * ratio, h),
                    cornerRadius = CornerRadius(5f, 5f)
                )
            }
        } else if (status == DownloadStatus.COMPLETED) {
            drawRoundRect(
                color = EmeraldSpeedBright,
                topLeft = Offset.Zero,
                size = Size(w, h),
                cornerRadius = CornerRadius(5f, 5f)
            )
        }
    }
}

@Composable
fun FileCategoryBadge(
    category: FileCategory,
    modifier: Modifier = Modifier
) {
    val (icon, tint, container) = when (category) {
        FileCategory.VIDEO -> Triple(Icons.Rounded.Movie, Color(0xFF7C4DFF), Color(0xFF7C4DFF).copy(alpha = 0.14f))
        FileCategory.AUDIO -> Triple(Icons.Rounded.AudioFile, Color(0xFFFF6D00), Color(0xFFFF6D00).copy(alpha = 0.14f))
        FileCategory.ARCHIVE -> Triple(Icons.Rounded.FolderZip, AmberWarning, AmberWarning.copy(alpha = 0.15f))
        FileCategory.APK -> Triple(Icons.Rounded.Android, EmeraldSpeedBright, EmeraldSpeedBright.copy(alpha = 0.15f))
        FileCategory.DOCUMENT -> Triple(Icons.Rounded.Description, CobaltBright, CobaltBright.copy(alpha = 0.15f))
        FileCategory.IMAGE -> Triple(Icons.Rounded.Image, CyanTelemetry, CyanTelemetry.copy(alpha = 0.15f))
        else -> Triple(Icons.Rounded.InsertDriveFile, MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainerHigh)
    }

    Box(
        modifier = modifier
            .size(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(container),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = category.labelVi,
            tint = tint,
            modifier = Modifier.size(24.dp)
        )
    }
}
