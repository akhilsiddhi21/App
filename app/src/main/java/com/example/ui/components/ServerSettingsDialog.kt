package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.GenerationMode
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.viewmodel.ServerHealthUiState

@Composable
fun ServerSettingsDialog(
    generationMode: GenerationMode,
    currentUrl: String,
    healthState: ServerHealthUiState,
    onSelectMode: (GenerationMode) -> Unit,
    onSaveAndTest: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draftUrl by remember(currentUrl) { mutableStateOf(currentUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Dns,
                contentDescription = "Backend Server Settings",
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text("FastAPI Backend Server", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Use Remote TripoSR Server", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (generationMode == GenerationMode.ON_DEVICE)
                                "Off (Recommended): Builds DFF + TXD directly on your phone."
                            else
                                "On: Sends photo to external GPU FastAPI server.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = generationMode == GenerationMode.REMOTE_SERVER,
                        onCheckedChange = { useRemote ->
                            onSelectMode(
                                if (useRemote) GenerationMode.REMOTE_SERVER else GenerationMode.ON_DEVICE
                            )
                        },
                        modifier = Modifier.testTag("toggle_remote_server_switch")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                Text(
                    text = "Optional: Point DFF Maker to a local or cloud GPU FastAPI server running TripoSR + headless Blender.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    label = { Text("Server Base URL") },
                    placeholder = { Text("http://10.0.2.2:8000") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("server_url_input")
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = draftUrl == "http://10.0.2.2:8000",
                        onClick = { draftUrl = "http://10.0.2.2:8000" },
                        label = { Text("Emulator", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("preset_emulator_url")
                    )
                    FilterChip(
                        selected = draftUrl == "http://127.0.0.1:8000",
                        onClick = { draftUrl = "http://127.0.0.1:8000" },
                        label = { Text("ADB Reverse", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("preset_localhost_url")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                when (healthState) {
                    ServerHealthUiState.Idle -> {
                        Text(
                            "Tap Test & Save to verify Blender, TripoSR, and template_car.dff.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    ServerHealthUiState.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Checking /health...", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    is ServerHealthUiState.Online -> {
                        val h = healthState.health
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Rounded.CloudDone,
                                        contentDescription = "Server Online",
                                        tint = StatusSuccess,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Server Online",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = StatusSuccess
                                    )
                                }
                                CapabilityRow("Blender Headless", h.blenderAvailable)
                                CapabilityRow("TripoSR Weights / Torch", h.triposrAvailable)
                                CapabilityRow("CUDA GPU Acceleration", h.cudaAvailable, warnOnly = true)
                                CapabilityRow("template_car.dff", h.templateDffPresent)
                                CapabilityRow("PVRTexToolCLI (Optional)", h.pvrtextoolAvailable, warnOnly = true)
                            }
                        }
                    }

                    is ServerHealthUiState.Offline -> {
                        Surface(
                            color = StatusError.copy(alpha = 0.14f),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ErrorOutline,
                                    contentDescription = "Server Offline",
                                    tint = StatusError
                                )
                                Text(
                                    text = healthState.reason,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = StatusError
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSaveAndTest(draftUrl) },
                modifier = Modifier.testTag("save_test_server_button")
            ) {
                Text("Save & Test")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("close_server_dialog_button")
            ) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun CapabilityRow(label: String, available: Boolean, warnOnly: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
        val tint = when {
            available -> StatusSuccess
            warnOnly -> StatusWarning
            else -> StatusError
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (available) Icons.Rounded.CheckCircle else Icons.Rounded.Close,
                contentDescription = if (available) "$label available" else "$label missing",
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (available) "READY" else if (warnOnly) "CPU/ALT" else "MISSING",
                style = MaterialTheme.typography.labelSmall,
                color = tint
            )
        }
    }
}
