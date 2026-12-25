package dev.liltorch.mobile.ui.screens.onboarding

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.liltorch.mobile.LilTorchContainer
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.ui.components.AnimatedProgressCard
import dev.liltorch.mobile.ui.components.GlassCard
import dev.liltorch.mobile.ui.components.StatusPill
import dev.liltorch.mobile.ui.theme.LilTorchColors
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(
    container: LilTorchContainer,
    onFinish: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val hardware by container.hardwareProfile.collectAsState()
    val models by container.modelRepository.observeModels().collectAsState(initial = emptyList())
    val validations by container.validationResults.collectAsState()
    val binaryReady = remember { container.inferenceEngine.isBinaryAvailable() }

    var step by remember { mutableIntStateOf(0) }
    var importProgress by remember { mutableFloatStateOf(0f) }
    var importMessage by remember { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isValidating by remember { mutableStateOf(false) }
    var validationStatus by remember { mutableStateOf("") }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isImporting = true
            errorMessage = null
            val res = container.modelRepository.importFromUri(uri) { p, msg ->
                importProgress = p
                importMessage = msg
            }
            isImporting = false
            res.onSuccess { imported ->
                container.settingsStore.update { it.copy(activeModelId = imported.id) }
            }.onFailure { err ->
                errorMessage = err.message ?: "Failed to import GGUF model."
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.background,
                        Color(0xFF0E1022),
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .safeDrawingPadding()
            .padding(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top step indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(4) { idx ->
                        Box(
                            modifier = Modifier
                                .height(4.dp)
                                .width(if (idx == step) 28.dp else 12.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (idx <= step) LilTorchColors.Indigo
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                        )
                    }
                }
                Text(
                    text = "Step ${step + 1} / 4",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Main step content
            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 20.dp),
                label = "onboarding_step"
            ) { currentStep ->
                when (currentStep) {
                    0 -> IntroStep()
                    1 -> HardwareStep(hardware = hardware, binaryReady = binaryReady)
                    2 -> ImportModelStep(
                        importedCount = models.size,
                        isImporting = isImporting,
                        importProgress = importProgress,
                        importMessage = importMessage,
                        errorMessage = errorMessage,
                        onPickModel = { modelPicker.launch(arrayOf("*/*")) }
                    )
                    else -> ValidateStep(
                        binaryReady = binaryReady,
                        hasModel = models.isNotEmpty(),
                        isValidating = isValidating,
                        statusText = validationStatus,
                        validations = validations,
                        errorMessage = errorMessage,
                        onRunValidation = {
                            scope.launch {
                                isValidating = true
                                errorMessage = null
                                val res = container.coordinator.runCorrectnessSuite(
                                    backend = ExecutionBackend.NPU_HEXAGON
                                ) { status -> validationStatus = status }
                                isValidating = false
                                res.onSuccess {
                                    validationStatus = it.details
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "Validation failed"
                                }
                            }
                        }
                    )
                }
            }

            // Navigation actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (step > 0) {
                    OutlinedButton(
                        onClick = { step -= 1 },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Back")
                    }
                }
                Button(
                    onClick = {
                        if (step < 3) {
                            step += 1
                        } else {
                            scope.launch {
                                container.settingsStore.update { it.copy(onboardingCompleted = true) }
                                onFinish()
                            }
                        }
                    },
                    modifier = Modifier.weight(1.4f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LilTorchColors.Indigo),
                    enabled = !isImporting
                ) {
                    Text(
                        text = when (step) {
                            0 -> "Get Started"
                            3 -> "Enter LilTorch"
                            else -> "Continue"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun IntroStep() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(listOf(LilTorchColors.Indigo, LilTorchColors.Violet))
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.LocalFireDepartment,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(34.dp)
            )
        }
        Text(
            text = "Welcome to LilTorch",
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = "A privacy-first, offline-first AI inference platform designed to run open-source GGUF models locally with intelligent Snapdragon hardware adaptation.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        GlassCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.Shield, contentDescription = null, tint = LilTorchColors.Periwinkle)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Zero Cloud Telemetry", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Prompts, responses, and local GGUF weights stay strictly on your device. No root required.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        GlassCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.Memory, contentDescription = null, tint = LilTorchColors.Emerald)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Adaptive Runtime", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Selects between Hexagon HTP0 NPU, Adreno OpenCL GPU, and ARM64 CPU based on validation, memory, battery, and thermals.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun HardwareStep(
    hardware: dev.liltorch.mobile.domain.model.HardwareProfile?,
    binaryReady: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Hardware Detection", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Inspecting your device capabilities for llama.cpp b13630.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (hardware != null) {
            GlassCard(accentBorder = if (hardware.isPrimaryTargetDevice) LilTorchColors.Emerald.copy(alpha = 0.5f) else null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("${hardware.manufacturer} ${hardware.model}", style = MaterialTheme.typography.titleLarge)
                        Text("Android ${hardware.androidVersion} • ${hardware.socModel}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusPill(
                        label = if (hardware.isPrimaryTargetDevice) "Primary Target" else hardware.primaryAbi,
                        color = if (hardware.isPrimaryTargetDevice) LilTorchColors.Emerald else LilTorchColors.Periwinkle
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                HardwareLine("CPU", "${hardware.cpuCores} cores (${hardware.primaryAbi})")
                HardwareLine("GPU", hardware.gpuRendererLabel)
                HardwareLine("RAM", "%.2f GiB free / %.2f GiB total".format(
                    hardware.availableRamBytes / 1073741824.0,
                    hardware.totalRamBytes / 1073741824.0
                ))
                HardwareLine("OpenCL lib", if (hardware.openClLibraryPresent) "Present" else "Not found")
                HardwareLine("Hexagon FastRPC", if (hardware.cdsprpcLibraryPresent) "Present" else "Not found")
                HardwareLine("Packaged b13630", if (binaryReady) "Ready" else "Not staged in jniLibs")
            }
        }
        if (!binaryReady) {
            GlassCard(accentBorder = LilTorchColors.Amber.copy(alpha = 0.45f)) {
                Text("Native runtime not staged yet", style = MaterialTheme.typography.titleMedium, color = LilTorchColors.Amber)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Run scripts/fetch_llama_cpp.sh on your build machine before compiling to embed the verified b13630 Snapdragon binaries. You can still finish onboarding and explore the app.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HardwareLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ImportModelStep(
    importedCount: Int,
    isImporting: Boolean,
    importProgress: Float,
    importMessage: String,
    errorMessage: String?,
    onPickModel: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Import Local GGUF Model", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Select an existing GGUF file from device storage using Android's Storage Access Framework. No re-download required.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        GlassCard {
            Text("Tested Initial Model", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text("Qwen2.5-3B-Instruct-Q4_0.gguf (~1.86 GiB)", style = MaterialTheme.typography.bodyMedium, color = LilTorchColors.Periwinkle)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "SHA-256 auto-verified on import against the reference hash.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = onPickModel,
                enabled = !isImporting,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LilTorchColors.Indigo),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Select GGUF File")
            }
        }
        if (isImporting) {
            AnimatedProgressCard(
                title = "Importing & Hashing",
                detail = importMessage,
                progress = importProgress
            )
        }
        if (importedCount > 0) {
            StatusPill(label = "$importedCount model(s) imported into private storage", color = LilTorchColors.Emerald)
        }
        if (!errorMessage.isNullOrBlank()) {
            GlassCard(accentBorder = LilTorchColors.Rose.copy(alpha = 0.5f)) {
                Text(errorMessage, style = MaterialTheme.typography.bodyMedium, color = LilTorchColors.Rose)
            }
        }
    }
}

@Composable
private fun ValidateStep(
    binaryReady: Boolean,
    hasModel: Boolean,
    isValidating: Boolean,
    statusText: String,
    validations: Map<ExecutionBackend, dev.liltorch.mobile.domain.model.BackendValidationResult>,
    errorMessage: String?,
    onRunValidation: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Backend Validation", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Verify real response quality (math, facts, code) before trusting throughput metrics. Guards against the Hexagon HMX corruption bug by enforcing GGML_HEXAGON_NHMX=0.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        GlassCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.Verified, contentDescription = null, tint = LilTorchColors.Periwinkle)
                Text("5 Correctness Checks Ready", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "17+25=42 • 12×9=108 • Capital of India • Python s[::-1] • RAM vs Storage",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = onRunValidation,
                enabled = binaryReady && hasModel && !isValidating,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LilTorchColors.Violet)
            ) {
                Text(if (isValidating) "Validating..." else "Run NPU Correctness Check")
            }
            if (!binaryReady || !hasModel) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "You can skip this now and run validation later from Hardware Diagnostics.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (statusText.isNotBlank()) {
            StatusPill(label = statusText, color = LilTorchColors.Periwinkle)
        }
        validations.values.forEach { res ->
            GlassCard(
                accentBorder = if (res.correctnessPassed) LilTorchColors.Emerald.copy(alpha = 0.5f)
                else LilTorchColors.Rose.copy(alpha = 0.5f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(res.backend.displayName, style = MaterialTheme.typography.titleMedium)
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = if (res.correctnessPassed) LilTorchColors.Emerald else LilTorchColors.Rose
                    )
                }
                Text(res.details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (!errorMessage.isNullOrBlank()) {
            GlassCard(accentBorder = LilTorchColors.Rose.copy(alpha = 0.5f)) {
                Text(errorMessage, style = MaterialTheme.typography.bodyMedium, color = LilTorchColors.Rose)
            }
        }
    }
}
