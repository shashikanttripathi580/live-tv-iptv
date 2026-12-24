package com.iptv.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.iptv.player.BuildConfig
import com.iptv.player.update.AppUpdateInfo

data class UpdateUiState(
    val showDialog: Boolean = false,
    val manifestUrl: String = "",
    val isChecking: Boolean = false,
    val updateInfo: AppUpdateInfo? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Int = 0,
    val needsInstallPermission: Boolean = false,
    val statusMessage: String? = null
)

@Composable
fun UpdateDialog(
    state: UpdateUiState,
    onCheckUpdates: (String) -> Unit,
    onDownloadAndInstall: (AppUpdateInfo) -> Unit,
    onOpenInstallSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    if (!state.showDialog) return

    var urlInput by remember(state.manifestUrl) { mutableStateOf(state.manifestUrl) }

    AlertDialog(
        onDismissRequest = { if (!state.isDownloading) onDismiss() },
        title = {
            Text(
                text = "App OTA Updates",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Installed: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("Update JSON or GitHub Release URL") },
                    placeholder = { Text("https://.../version.json") },
                    singleLine = true,
                    enabled = !state.isChecking && !state.isDownloading,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                if (state.isChecking) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Checking for updates...",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (state.isDownloading) {
                    LinearProgressIndicator(
                        progress = { state.downloadProgress / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Downloading update... ${state.downloadProgress}%",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                val info = state.updateInfo
                if (info != null && info.isUpdateAvailable && !state.isDownloading) {
                    Text(
                        text = "New Version Available: v${info.versionName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = info.changelog,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!state.statusMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (state.needsInstallPermission) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Permission required: Enable 'Allow from this source' in Settings, then tap Download & Install again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            when {
                state.needsInstallPermission -> {
                    Button(onClick = onOpenInstallSettings) {
                        Text("Open Settings")
                    }
                }
                state.updateInfo?.isUpdateAvailable == true && !state.isDownloading -> {
                    Button(onClick = { onDownloadAndInstall(state.updateInfo) }) {
                        Text("Download & Install")
                    }
                }
                else -> {
                    Button(
                        onClick = { onCheckUpdates(urlInput) },
                        enabled = urlInput.isNotBlank() && !state.isChecking && !state.isDownloading
                    ) {
                        Text("Check Updates")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !state.isDownloading
            ) {
                Text("Close")
            }
        }
    )
}
