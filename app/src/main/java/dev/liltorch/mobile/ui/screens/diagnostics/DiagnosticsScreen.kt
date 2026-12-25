package dev.liltorch.mobile.ui.screens.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.liltorch.mobile.BuildConfig
import dev.liltorch.mobile.LilTorchContainer
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.ui.components.GlassCard
import dev.liltorch.mobile.ui.components.SectionHeader
import dev.liltorch.mobile.ui.components.StatusPill
import dev.liltorch.mobile.ui.theme.LilTorchColors
import kotlinx.coroutines.launch

@Composable
fun DiagnosticsScreen(container: LilTorchContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hw by container.hardwareProfile.collectAsState()
    val detectedDevices by container.detectedDevices.collectAsState()
    val validations by container.validationResults.collectAsState()

    var testingBackend by remember { mutableStateOf<ExecutionBackend?>(null) }
    var testStatus by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Hardware Diagnostics",
                subtitle = "Non-root inspection of CPU, GPU, Hexagon NPU & runtime build",
                trailing = {
                    OutlinedButton(
                        onClick = { container.refreshHardware(context.applicationContext as android.app.Application) },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Refresh")
                    }
                }
            )
        }

        // Engine & Build version
        item {
            GlassCard(contentPadding = 14) {
                Text("Engine & Build", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                DiagRow("App Version", BuildConfig.VERSION_NAME)
                DiagRow("Inference Engine", container.inferenceEngine.engineName)
                DiagRow("llama.cpp Build", "${BuildConfig.LLAMA_CPP_TAG} (${BuildConfig.LLAMA_CPP_COMMIT.take(9)})")
                DiagRow("JNI Built In-Process", if (BuildConfig.JNI_BUILD_ENABLED) "Yes" else "No (loopback server)")
                DiagRow("Packaged Binary", if (container.inferenceEngine.isBinaryAvailable()) "Available" else "Not staged")
                DiagRow("Detected Devices", detectedDevices.ifEmpty { listOf("None / binary absent") }.joinToString(", "))
            }
        }

        hw?.let { profile ->
            item {
                GlassCard(
                    accentBorder = if (profile.isPrimaryTargetDevice) LilTorchColors.Emerald.copy(alpha = 0.45f) else null,
                    contentPadding = 14
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Device & SoC", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = if (profile.isPrimaryTargetDevice) "RMX3853 Match" else profile.primaryAbi,
                            color = if (profile.isPrimaryTargetDevice) LilTorchColors.Emerald else LilTorchColors.Periwinkle
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    DiagRow("Device", "${profile.manufacturer} ${profile.model} (${profile.device})")
                    DiagRow("SoC / Board", "${profile.socModel} / ${profile.hardwareBoard}")
                    DiagRow("Android", "${profile.androidVersion} (API ${profile.sdkInt})")
                    DiagRow("ABIs", profile.supportedAbis.joinToString(", "))
                }
            }

            item {
                GlassCard(contentPadding = 14) {
                    Text("CPU, GPU & NPU Probes", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    DiagRow("CPU Cores", "${profile.cpuCores} cores")
                    if (profile.cpuMaxFreqMhz.isNotEmpty()) {
                        DiagRow("Max Clocks (MHz)", profile.cpuMaxFreqMhz.distinct().sortedDescending().joinToString(" / "))
                    }
                    DiagRow("GLES GPU Renderer", profile.gpuRendererLabel)
                    DiagRow("libOpenCL.so", yesNo(profile.openClLibraryPresent))
                    DiagRow("libcdsprpc.so", yesNo(profile.cdsprpcLibraryPresent))
                    DiagRow("/dev/adsprpc-smd", yesNo(profile.adsprpcNodePresent))
                    DiagRow("libggml-htp-*.so", yesNo(profile.hexagonHtpLibPresent))
                    DiagRow("libllama_server.so", yesNo(profile.packagedServerPresent))
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Note: Termux hardware access does not guarantee APK sandbox access. Always run standalone APK validation below.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Per-backend validation triggers
        item {
            GlassCard(contentPadding = 14) {
                Text("Standalone APK Backend Validation", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Runs the 5 correctness checks (17+25, 12×9, New Delhi, s[::-1], RAM vs storage) and detects Hexagon HMX output corruption.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(ExecutionBackend.NPU_HEXAGON, ExecutionBackend.GPU_OPENCL, ExecutionBackend.CPU).forEach { backend ->
                        Button(
                            onClick = {
                                scope.launch {
                                    testingBackend = backend
                                    testStatus = "Testing ${backend.shortLabel}..."
                                    val res = container.coordinator.runCorrectnessSuite(backend) { testStatus = it }
                                    testingBackend = null
                                    testStatus = res.fold(
                                        onSuccess = { "${backend.shortLabel}: ${it.details}" },
                                        onFailure = { "${backend.shortLabel} failed: ${it.message}" }
                                    )
                                }
                            },
                            enabled = testingBackend == null,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LilTorchColors.Indigo),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(backend.shortLabel)
                        }
                    }
                }
                if (testStatus.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(testStatus, style = MaterialTheme.typography.labelSmall, color = LilTorchColors.Periwinkle)
                }
                validations.values.forEach { res ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(res.backend.displayName, style = MaterialTheme.typography.bodyMedium)
                        StatusPill(
                            label = if (res.correctnessPassed) "PASS ${res.passedCount}/${res.totalCount}" else "FAIL ${res.passedCount}/${res.totalCount}",
                            color = if (res.correctnessPassed) LilTorchColors.Emerald else LilTorchColors.Rose
                        )
                    }
                }
            }
        }

        item {
            val cpuFeatures by container.cpuFeatures.collectAsState()
            val caps = remember(hw, cpuFeatures, validations) {
                container.crossPlatformBackends.map { backend ->
                    val validated = when (backend.backendId) {
                        "arm_cpu" -> validations[ExecutionBackend.CPU]?.correctnessPassed == true
                        "snapdragon_opencl" -> validations[ExecutionBackend.GPU_OPENCL]?.correctnessPassed == true
                        "snapdragon_hexagon" -> validations[ExecutionBackend.NPU_HEXAGON]?.correctnessPassed == true
                        else -> false
                    }
                    backend.probeCapability(hw, cpuFeatures, container.vulkanSupported, validated)
                }
            }
            GlassCard(contentPadding = 14) {
                Text("Cross-Platform Backend Matrix", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "ARM64 ISA: ${cpuFeatures.rawFlagsSummary} • Vulkan feature: ${if (container.vulkanSupported) "Yes" else "No"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LilTorchColors.Periwinkle
                )
                Spacer(modifier = Modifier.height(8.dp))
                caps.forEach { cap ->
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(cap.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            StatusPill(
                                label = cap.maturity.label,
                                color = when {
                                    cap.isValidatedInApk -> LilTorchColors.Emerald
                                    cap.isAvailableOnDevice -> LilTorchColors.Periwinkle
                                    else -> LilTorchColors.Amber
                                }
                            )
                        }
                        Text(cap.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item {
            GlassCard(contentPadding = 14) {
                Text("MediaTek Dimensity Compatibility (Evaluation)", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Qualcomm Hexagon flags are never applied to MediaTek. GGUF cannot run directly on MediaTek NPU (requires .litertlm + NeuroPilot). Untested SoCs are marked honestly.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                dev.liltorch.mobile.domain.runtime.backends.DeviceCompatibilityDatabase.entries.forEach { entry ->
                    val shortName = entry.marketingName.substringAfter("MediaTek ").substringBefore(" (")
                    DiagRow(entry.socCode, "$shortName • ${entry.status.label}")
                }
            }
        }

        item {
            GlassCard(contentPadding = 14) {
                Text("OCR Packs & Vision (libmtmd) Status", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                dev.liltorch.mobile.domain.imageint.OcrLanguageRegistry.packs.forEach { pack ->
                    Column(modifier = Modifier.padding(vertical = 3.dp)) {
                        Text("${pack.displayName} (${pack.engine})", style = MaterialTheme.typography.bodyMedium)
                        Text(pack.notes, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Vision Model Candidates (Not Auto-Activated)", style = MaterialTheme.typography.labelLarge, color = LilTorchColors.Periwinkle)
                dev.liltorch.mobile.domain.runtime.vision.VisionMemoryAdmission.candidates.forEach { c ->
                    Column(modifier = Modifier.padding(vertical = 3.dp)) {
                        Text("${c.displayName} • ~${c.estimatedTotalRamGiB} GiB RAM (${c.license})", style = MaterialTheme.typography.bodyMedium)
                        Text(c.npuAssumptionWarning, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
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

private fun yesNo(flag: Boolean): String = if (flag) "Present" else "Not found"
