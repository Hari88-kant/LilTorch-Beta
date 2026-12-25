package dev.liltorch.mobile.ui.screens.models

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.liltorch.mobile.LilTorchContainer
import dev.liltorch.mobile.domain.format.ModelFormatRegistry
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.VerificationStatus
import dev.liltorch.mobile.ui.components.AnimatedProgressCard
import dev.liltorch.mobile.ui.components.GlassCard
import dev.liltorch.mobile.ui.components.SectionHeader
import dev.liltorch.mobile.ui.components.StatusPill
import dev.liltorch.mobile.ui.theme.LilTorchColors
import kotlinx.coroutines.launch

@Composable
fun ModelLibraryScreen(container: LilTorchContainer) {
    val scope = rememberCoroutineScope()
    val models by container.modelRepository.observeModels().collectAsState(initial = emptyList())
    val loadState by container.coordinator.loadState.collectAsState()
    val hardware by container.hardwareProfile.collectAsState()

    var usedBytes by remember { mutableLongStateOf(0L) }
    var isImporting by remember { mutableStateOf(false) }
    var importProgress by remember { mutableFloatStateOf(0f) }
    var importStatus by remember { mutableStateOf("") }
    var verifyingId by remember { mutableStateOf<String?>(null) }
    var verifyProgress by remember { mutableFloatStateOf(0f) }
    var messageBanner by remember { mutableStateOf<String?>(null) }
    var isErrorBanner by remember { mutableStateOf(false) }
    var deleteCandidate by remember { mutableStateOf<ModelRecord?>(null) }

    LaunchedEffect(models) {
        usedBytes = container.modelRepository.totalStorageBytes()
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isImporting = true
            messageBanner = null
            val res = container.modelRepository.importFromUri(uri) { p, msg ->
                importProgress = p
                importStatus = msg
            }
            isImporting = false
            res.onSuccess {
                isErrorBanner = false
                messageBanner = "Imported ${it.displayName} (${it.verificationStatus.name})"
                usedBytes = container.modelRepository.totalStorageBytes()
            }.onFailure { err ->
                isErrorBanner = true
                messageBanner = err.message ?: "Import failed."
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Model Library",
                subtitle = "Private local storage • Formats: ${ModelFormatRegistry.supportedFormats().joinToString(", ")}",
                trailing = {
                    Button(
                        onClick = { modelPicker.launch(arrayOf("*/*")) },
                        enabled = !isImporting,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LilTorchColors.Indigo)
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import")
                    }
                }
            )
        }

        item {
            val freeStorageGiB = (hardware?.availableStorageBytes ?: 0L) / 1_073_741_824.0
            GlassCard(contentPadding = 14) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Storage Usage", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "%.2f GiB used by models • %.1f GiB free on device".format(
                                usedBytes / 1_073_741_824.0,
                                freeStorageGiB
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(label = "${models.size} local", color = LilTorchColors.Periwinkle)
                }
            }
        }

        if (isImporting) {
            item {
                AnimatedProgressCard(
                    title = "Importing GGUF Model",
                    detail = importStatus,
                    progress = importProgress
                )
            }
        }

        if (verifyingId != null) {
            item {
                AnimatedProgressCard(
                    title = "Verifying SHA-256 Integrity",
                    detail = "Streaming file checksum...",
                    progress = verifyProgress
                )
            }
        }

        if (loadState.isLoading) {
            item {
                AnimatedProgressCard(
                    title = "Loading Model into Runtime",
                    detail = loadState.message,
                    progress = loadState.progress
                )
            }
        }

        val banner = messageBanner ?: loadState.error
        if (!banner.isNullOrBlank()) {
            item {
                GlassCard(
                    accentBorder = (if (isErrorBanner || loadState.error != null) LilTorchColors.Rose else LilTorchColors.Emerald).copy(alpha = 0.5f),
                    contentPadding = 12
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isErrorBanner || loadState.error != null) LilTorchColors.Rose else LilTorchColors.Emerald
                    )
                }
            }
        }

        if (models.isEmpty()) {
            item {
                GlassCard(contentPadding = 20) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No models imported yet", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Import an existing local GGUF file (such as Qwen2.5-3B-Instruct-Q4_0.gguf, ~1.86 GiB) via Android's Storage Access Framework. LilTorch never forces a re-download.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = { modelPicker.launch(arrayOf("*/*")) },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LilTorchColors.Indigo)
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Select Local GGUF")
                        }
                    }
                }
            }
        }

        items(models, key = { it.id }) { model ->
            val isLoaded = loadState.activeState.isLoaded && loadState.activeState.modelId == model.id
            ModelCard(
                model = model,
                isLoaded = isLoaded,
                isBusy = loadState.isLoading || verifyingId == model.id,
                onLoadToggle = {
                    scope.launch {
                        messageBanner = null
                        if (isLoaded) {
                            container.coordinator.unloadModel()
                            isErrorBanner = false
                            messageBanner = "Unloaded ${model.displayName}."
                        } else {
                            val res = container.coordinator.loadModelAdaptive(model)
                            res.onFailure {
                                isErrorBanner = true
                                messageBanner = it.message
                            }
                        }
                    }
                },
                onVerify = {
                    scope.launch {
                        verifyingId = model.id
                        verifyProgress = 0f
                        val res = container.modelRepository.verifyModel(model.id) { verifyProgress = it }
                        verifyingId = null
                        res.onSuccess {
                            isErrorBanner = it.verificationStatus == VerificationStatus.MISMATCH
                            messageBanner = "SHA-256: ${it.verificationStatus.name}"
                        }.onFailure {
                            isErrorBanner = true
                            messageBanner = it.message
                        }
                    }
                },
                onDelete = { deleteCandidate = model }
            )
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }

    deleteCandidate?.let { model ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("Delete Model?") },
            text = {
                Text("Remove '${model.fileName}' (%.2f GiB) from LilTorch private storage? Your original file selected in SAF will not be touched.".format(model.sizeGiB))
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteCandidate = null
                    scope.launch {
                        if (loadState.activeState.modelId == model.id) {
                            container.coordinator.unloadModel()
                        }
                        container.modelRepository.deleteModel(model.id)
                        usedBytes = container.modelRepository.totalStorageBytes()
                    }
                }) {
                    Text("Delete", color = LilTorchColors.Rose)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ModelCard(
    model: ModelRecord,
    isLoaded: Boolean,
    isBusy: Boolean,
    onLoadToggle: () -> Unit,
    onVerify: () -> Unit,
    onDelete: () -> Unit
) {
    val badgeColor = when (model.verificationStatus) {
        VerificationStatus.VERIFIED_MATCH -> LilTorchColors.Emerald
        VerificationStatus.MISMATCH, VerificationStatus.FAILED -> LilTorchColors.Rose
        VerificationStatus.COMPUTED_ONLY -> LilTorchColors.Sky
        VerificationStatus.UNVERIFIED -> LilTorchColors.Amber
    }

    GlassCard(
        accentBorder = if (isLoaded) LilTorchColors.Emerald.copy(alpha = 0.55f) else null,
        contentPadding = 14
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    "${model.fileName} • %.2f GiB".format(model.sizeGiB),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(
                label = if (isLoaded) "Loaded" else model.verificationStatus.name.replace('_', ' '),
                color = if (isLoaded) LilTorchColors.Emerald else badgeColor
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            model.architecture?.let { StatusPill(label = it, color = LilTorchColors.Periwinkle, showDot = false) }
            model.quantization?.let { StatusPill(label = it, color = LilTorchColors.Violet, showDot = false) }
            model.parameterCountLabel?.let { StatusPill(label = it, color = LilTorchColors.Sky, showDot = false) }
            model.chatTemplateHint?.let { StatusPill(label = it, color = LilTorchColors.IndigoSoft, showDot = false) }
        }
        if (model.trainedContextLength != null || model.ggufVersion != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "GGUF v${model.ggufVersion ?: "?"} • Trained ctx: ${model.trainedContextLength ?: "unknown"} • Tensors: ${model.tensorCount ?: "?"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        model.sha256?.let { sha ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "SHA-256: ${sha.take(16)}…${sha.takeLast(8)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onLoadToggle,
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isLoaded) LilTorchColors.Rose.copy(alpha = 0.85f) else LilTorchColors.Indigo
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text(if (isLoaded) "Unload" else "Load")
            }
            OutlinedButton(
                onClick = onVerify,
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Outlined.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Verify")
            }
            IconButton(onClick = onDelete, enabled = !isBusy) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete model", tint = LilTorchColors.Rose)
            }
        }
    }
}
