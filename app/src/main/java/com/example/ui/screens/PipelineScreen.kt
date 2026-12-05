package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.PipelineStage
import com.example.data.model.ValidationReport
import com.example.ui.components.Car3DPreviewCanvas
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.viewmodel.DffMakerUiState

private val ORDERED_STEPS = listOf(
    PipelineStage.QUEUED,
    PipelineStage.TRIPOSR,
    PipelineStage.BLENDER_CLEAN,
    PipelineStage.PART_SPLIT,
    PipelineStage.TEXTURE_PREP,
    PipelineStage.EXPORT_DFF,
    PipelineStage.EXPORT_TXD,
    PipelineStage.VALIDATE
)

@Composable
fun PipelineScreen(
    uiState: DffMakerUiState,
    onDownloadAndSave: () -> Unit,
    onSharePair: () -> Unit,
    onBackToStudio: () -> Unit
) {
    val job = uiState.activeJob
    val context = LocalContext.current
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { _ -> onDownloadAndSave() }
    )
    val triggerDownloadAndSave: () -> Unit = {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            legacyStorageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            onDownloadAndSave()
        }
    }

    if (job == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.AccountTree,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(56.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text("No Active Conversion Job", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "Pick a car reference photo in Mod Studio and start a job to monitor TripoSR, Blender, and RenderWare DFF/TXD validation here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onBackToStudio,
                modifier = Modifier.testTag("empty_pipeline_go_studio")
            ) {
                Text("Go to Mod Studio")
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Job Progress Header Card
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "${job.modelName}.dff + .txd",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "Job ${job.jobId} • ${job.carPreset.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "${job.progress}%",
                                style = MaterialTheme.typography.headlineSmall,
                                color = when (job.status) {
                                    PipelineStage.COMPLETED -> StatusSuccess
                                    PipelineStage.FAILED -> StatusError
                                    else -> MaterialTheme.colorScheme.primary
                                }
                            )
                        }

                        LinearProgressIndicator(
                            progress = { (job.progress / 100f).coerceIn(0f, 1f) },
                            color = when (job.status) {
                                PipelineStage.COMPLETED -> StatusSuccess
                                PipelineStage.FAILED -> StatusError
                                else -> MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text(
                            text = job.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Clear Failure Card if a pipeline step fails
                AnimatedVisibility(visible = job.status == PipelineStage.FAILED || uiState.errorMessage != null) {
                    Surface(
                        color = StatusError.copy(alpha = 0.14f),
                        shape = MaterialTheme.shapes.large,
                        border = BorderStroke(1.dp, StatusError.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = "Pipeline error", tint = StatusError)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Pipeline Step Failed",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = StatusError
                                )
                            }
                            Text(
                                text = job.error ?: uiState.errorMessage ?: "Unknown server error.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            OutlinedButton(
                                onClick = onBackToStudio,
                                modifier = Modifier.testTag("retry_from_error_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Adjust Settings & Retry")
                            }
                        }
                    }
                }

                // Step-by-step Pipeline Checklist
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Conversion Pipeline", style = MaterialTheme.typography.titleLarge)
                        val currentOrder = job.status.orderIndex
                        ORDERED_STEPS.forEach { stage ->
                            val isDone = job.status == PipelineStage.COMPLETED ||
                                (currentOrder > stage.orderIndex && job.status != PipelineStage.FAILED)
                            val isActive = job.status == stage
                            val isFailedHere = job.status == PipelineStage.FAILED &&
                                job.logs.any { it.stage == stage } &&
                                job.logs.lastOrNull { it.stage != PipelineStage.FAILED }?.stage == stage

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                when {
                                    isDone -> Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = "Done",
                                        tint = StatusSuccess,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    isFailedHere -> Icon(
                                        Icons.Rounded.ErrorOutline,
                                        contentDescription = "Failed",
                                        tint = StatusError,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    isActive -> CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    else -> Icon(
                                        Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = "Pending",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Text(
                                    text = stage.stepLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = when {
                                        isDone -> MaterialTheme.colorScheme.onSurface
                                        isActive -> MaterialTheme.colorScheme.primary
                                        isFailedHere -> StatusError
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }

                // Interactive 3D Car Viewport (drag to orbit, inspect wheel pivots)
                uiState.preview3D?.let { preview ->
                    Car3DPreviewCanvas(preview = preview)
                }

                // Validation Report & Download CTA when completed
                job.validation?.let { report ->
                    ValidationReportCard(report = report)

                    if (uiState.statusBannerMessage != null) {
                        Surface(
                            color = StatusSuccess.copy(alpha = 0.14f),
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = "Saved", tint = StatusSuccess)
                                Column {
                                    Text(
                                        uiState.statusBannerMessage,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = StatusSuccess
                                    )
                                    uiState.lastSavedRecord?.let { rec ->
                                        Text(
                                            text = "${rec.dffPath}\n${rec.txdPath}",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = triggerDownloadAndSave,
                        enabled = !uiState.isDownloading && job.status == PipelineStage.COMPLETED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("download_save_button")
                    ) {
                        if (uiState.isDownloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Saving to /Download/DFFMaker/...")
                        } else {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.download_save_cta))
                        }
                    }

                    if (uiState.canShareLocalPair) {
                        OutlinedButton(
                            onClick = onSharePair,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("share_pair_button")
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Share .dff + .txd to ZArchiver / TXD Tool")
                        }
                    }
                }

                // Live Server Logs
                if (job.logs.isNotEmpty()) {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Server Log", style = MaterialTheme.typography.labelMedium)
                            job.logs.takeLast(8).forEach { entry ->
                                Text(
                                    text = "[${entry.progress}%] ${entry.message}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ValidationReportCard(report: ValidationReport) {
    var showFrames by remember { mutableStateOf(false) }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (report.passed) StatusSuccess.copy(alpha = 0.5f) else StatusError.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = null,
                        tint = if (report.passed) StatusSuccess else StatusError
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("RenderWare Validation", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    text = report.rwVersion,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "Triangles",
                    value = "${report.triangleCount} / ${report.maxTriangles}",
                    ok = report.triangleCount < report.maxTriangles,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Materials",
                    value = "${report.materialCount} / ${report.maxMaterials}",
                    ok = report.materialCount <= report.maxMaterials,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Max Tex",
                    value = "${report.maxTextureDimension}px",
                    ok = report.maxTextureDimension <= 512,
                    modifier = Modifier.weight(1f)
                )
            }

            if (report.textureFormats.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                report.textureFormats.forEach { (texName, fmt) ->
                    val size = report.textureSizes[texName] ?: "-"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(texName, style = MaterialTheme.typography.labelSmall)
                        Text("$size • $fmt", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }

            // Warnings List
            if (report.warnings.isNotEmpty()) {
                Surface(
                    color = StatusWarning.copy(alpha = 0.14f),
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.WarningAmber,
                                contentDescription = "Warnings",
                                tint = StatusWarning,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Warnings (${report.warnings.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = StatusWarning
                            )
                        }
                        report.warnings.forEach { warn ->
                            Text("• $warn", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            TextButton(
                onClick = { showFrames = !showFrames },
                modifier = Modifier.testTag("toggle_frames_button")
            ) {
                Icon(
                    imageVector = if (showFrames) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (showFrames) "Hide Frame Hierarchy & Wheel Pivots"
                    else "Inspect ${report.frameNames.size} Frames & ${report.wheelPivots.size} Wheel Pivots"
                )
            }

            AnimatedVisibility(visible = showFrames) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Wheel Dummy Pivots (GTA SA Meters)", style = MaterialTheme.typography.labelMedium)
                    report.wheelPivots.forEach { wp ->
                        Text(
                            text = "${wp.name}: (${wp.x}, ${wp.y}, ${wp.z})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("DFF Frame Nodes", style = MaterialTheme.typography.labelMedium)
                    Text(
                        text = report.frameNames.joinToString("  •  "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, ok: Boolean, modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = if (ok) StatusSuccess else StatusError
            )
        }
    }
}
