package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.DownloadEntity
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.util.UrlExtractor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplaceLinkDialog(
    task: DownloadEntity,
    onRefreshAuto: (Long) -> Unit,
    onConfirmReplace: (taskId: Long, newUrl: String, keepProgress: Boolean) -> Unit,
    onOpenSourcePageCapture: (DownloadEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val clipboard = LocalClipboardManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var newUrl by remember(task.id) { mutableStateOf(task.url) }
    var keepProgress by remember(task.id) {
        mutableStateOf(task.downloadedBytes > 0L && task.supportsRanges)
    }

    val isUrlValid = UrlExtractor.isValidHttpUrl(newUrl.trim())

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Link,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.replaceLinkDialogTitle,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = task.fileName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!task.errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = task.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedTextField(
                value = newUrl,
                onValueChange = { newUrl = it },
                label = { Text(strings.newUrlLabel) },
                singleLine = false,
                maxLines = 3,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                trailingIcon = {
                    Row {
                        if (newUrl.isNotEmpty()) {
                            IconButton(onClick = { newUrl = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = strings.clearSearchDesc)
                            }
                        }
                        IconButton(
                            onClick = {
                                val clip = clipboard.getText()?.text
                                val extracted = UrlExtractor.extractFirstHttpUrl(clip) ?: clip?.trim()
                                if (!extracted.isNullOrBlank()) newUrl = extracted
                            }
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = strings.pasteLinkDesc)
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("replace_link_url_input")
            )

            if (task.downloadedBytes > 0L) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = keepProgress,
                        onCheckedChange = { keepProgress = it }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.keepProgressLabel,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = strings.keepProgressHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onRefreshAuto(task.id)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("replace_dialog_auto_refresh_button")
                ) {
                    Icon(Icons.Rounded.Sync, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.refreshLinkBtn)
                }

                Button(
                    onClick = {
                        if (isUrlValid) {
                            onConfirmReplace(task.id, newUrl.trim(), keepProgress)
                        }
                    },
                    enabled = isUrlValid,
                    modifier = Modifier
                        .weight(1.2f)
                        .height(48.dp)
                        .testTag("replace_dialog_confirm_button")
                ) {
                    Text(strings.applyReplacementBtn)
                }
            }

            if (!task.sourcePageUrl.isNullOrBlank()) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenSourcePageCapture(task)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("replace_dialog_open_source_button")
                ) {
                    Icon(Icons.Rounded.Language, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.openSourcePageCaptureBtn)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text(strings.cancel)
                }
            }
        }
    }
}
