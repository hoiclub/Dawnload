package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.EmeraldSpeedBright
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.ui.viewmodel.AddDownloadDraft
import com.example.ui.viewmodel.LinkSource
import com.example.util.Formatters
import com.example.util.UrlExtractor
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddDownloadSheet(
    draft: AddDownloadDraft,
    onUrlChange: (String) -> Unit,
    onFileNameChange: (String) -> Unit,
    onThreadCountChange: (Int) -> Unit,
    onProbeClick: () -> Unit,
    onStartDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current

    val sourceLabel = when (draft.source) {
        LinkSource.MANUAL -> strings.srcManual
        LinkSource.INTERNAL_BROWSER -> strings.srcInternalBrowser
        LinkSource.BROWSER_SNIFFER -> strings.srcBrowserSniffer
        LinkSource.EXTERNAL_BROWSER -> strings.srcExternalBrowser
        LinkSource.CLIPBOARD -> strings.srcClipboard
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = sourceLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        if (draft.extractAudioOnly) {
                            Surface(
                                color = AmberWarning.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = strings.extractAudioBadge,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AmberWarning,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = strings.multiThreadTitle,
                        style = MaterialTheme.typography.headlineSmall
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = strings.closeDesc)
                }
            }

            OutlinedTextField(
                value = draft.url,
                onValueChange = onUrlChange,
                label = { Text(strings.urlLabel) },
                placeholder = { Text("https://example.com/file.zip") },
                leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null) },
                trailingIcon = {
                    Row {
                        IconButton(
                            onClick = {
                                val text = clipboard.getText()?.text
                                val extracted = UrlExtractor.extractFirstHttpUrl(text) ?: text.orEmpty()
                                if (extracted.isNotBlank()) {
                                    onUrlChange(extracted)
                                    onProbeClick()
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = strings.pasteLinkDesc)
                        }
                        IconButton(onClick = onProbeClick) {
                            Icon(Icons.Rounded.Refresh, contentDescription = strings.checkLinkDesc)
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("download_url_input")
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (draft.isProbing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp
                        )
                        Text(
                            text = strings.probingServer,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else if (draft.probeError != null) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = AmberWarning
                        )
                        Column {
                            Text(
                                text = "${strings.probeErrorPrefix} (${draft.probeError})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = strings.probeErrorHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = if (draft.supportsRanges) EmeraldSpeedBright else AmberWarning
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (draft.totalBytes > 0) {
                                    "${strings.sizePrefix}: ${Formatters.formatBytes(draft.totalBytes)}"
                                } else {
                                    "${strings.sizePrefix}: ${strings.sizeAutoOnStart}"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontFamily = JetBrainsMonoFontFamily
                            )
                            Text(
                                text = if (draft.supportsRanges) strings.rangeSupportedMsg else strings.singleThreadOrUncheckedMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = draft.fileName,
                onValueChange = onFileNameChange,
                label = { Text(strings.saveFileNameLabel) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("download_filename_input")
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.parallelThreadsLabel,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "${draft.threadCount} ${strings.threadsWord}",
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Slider(
                    value = draft.threadCount.toFloat(),
                    onValueChange = { onThreadCountChange(it.roundToInt()) },
                    valueRange = 1f..16f,
                    steps = 14
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(1, 4, 8, 12, 16).forEach { count ->
                        FilterChip(
                            selected = draft.threadCount == count,
                            onClick = { onThreadCountChange(count) },
                            label = { Text("$count ${strings.threadsWord}") }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                ) {
                    Text(strings.cancel)
                }
                Button(
                    onClick = onStartDownload,
                    enabled = draft.url.isNotBlank(),
                    modifier = Modifier
                        .weight(1.6f)
                        .height(50.dp)
                        .testTag("start_download_button")
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.startDownloadNow)
                }
            }
        }
    }
}
