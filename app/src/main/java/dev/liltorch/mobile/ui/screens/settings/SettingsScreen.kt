package dev.liltorch.mobile.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import dev.liltorch.mobile.LilTorchContainer
import dev.liltorch.mobile.data.diagnostics.DiagnosticsExporter
import dev.liltorch.mobile.domain.model.AppSettings
import dev.liltorch.mobile.domain.model.HexagonPowerMode
import dev.liltorch.mobile.domain.model.ThemeMode
import dev.liltorch.mobile.ui.components.GlassCard
import dev.liltorch.mobile.ui.components.ModeSelectorRow
import dev.liltorch.mobile.ui.components.SectionHeader
import dev.liltorch.mobile.ui.theme.LilTorchColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(container: LilTorchContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.settings.collectAsState(initial = AppSettings())
    val hardware by container.hardwareProfile.collectAsState()
    val telemetry by container.telemetryMonitor.snapshot.collectAsState()
    val validations by container.validationResults.collectAsState()

    var statusBanner by remember { mutableStateOf<String?>(null) }
    var showClearChatsDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val measured = container.database.benchmarkDao().getMeasuredRuns().map { it.toDomain() }
                val json = DiagnosticsExporter.exportJson(
                    hardware = hardware,
                    telemetry = telemetry,
                    validations = validations.values.toList(),
                    measuredRuns = measured
                )
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Could not open export destination.")
                }
            }.onSuccess {
                statusBanner = "Sanitized diagnostics JSON exported (zero prompts/responses)."
            }.onFailure { err ->
                statusBanner = "Export failed: ${err.message}"
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        scope.launch { container.settingsStore.update(transform) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings",
                subtitle = "Execution profiles, thermals, appearance, and privacy"
            )
        }

        if (!statusBanner.isNullOrBlank()) {
            item {
                GlassCard(accentBorder = LilTorchColors.Emerald.copy(alpha = 0.45f), contentPadding = 12) {
                    Text(statusBanner.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = LilTorchColors.Emerald)
                }
            }
        }

        // Execution Profile & Context
        item {
            GlassCard(contentPadding = 14) {
                Text("Execution Profile", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                ModeSelectorRow(
                    selected = settings.performanceMode,
                    onSelect = { mode -> updateSettings { it.copy(performanceMode = mode) } }
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    settings.performanceMode.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text("Context Length: ${settings.contextLength} tokens", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(512, 1024, 2048, 4096).forEach { ctx ->
                        FilterChip(
                            selected = settings.contextLength == ctx,
                            onClick = { updateSettings { it.copy(contextLength = ctx) } },
                            label = { Text("$ctx") }
                        )
                    }
                }
                ToggleRow(
                    title = "Memory-Mapped Loading (mmap)",
                    checked = settings.useMmap,
                    onCheckedChange = { v -> updateSettings { it.copy(useMmap = v) } }
                )
                ToggleRow(
                    title = "Prompt Cache Reuse",
                    checked = settings.promptCacheEnabled,
                    onCheckedChange = { v -> updateSettings { it.copy(promptCacheEnabled = v) } }
                )
            }
        }

        // Advanced Parameters
        item {
            GlassCard(contentPadding = 14) {
                ToggleRow(
                    title = "Advanced Parameter Overrides",
                    checked = settings.advancedOverrideEnabled,
                    onCheckedChange = { v -> updateSettings { it.copy(advancedOverrideEnabled = v) } }
                )
                if (settings.advancedOverrideEnabled) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("CPU Threads: ${settings.customCpuThreads}", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = settings.customCpuThreads.toFloat(),
                        onValueChange = { v -> updateSettings { it.copy(customCpuThreads = v.toInt()) } },
                        valueRange = 1f..8f,
                        steps = 6
                    )
                    Text("Hexagon Poll Budget: ${settings.customOpPoll} ms", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = settings.customOpPoll.toFloat(),
                        onValueChange = { v -> updateSettings { it.copy(customOpPoll = v.toInt()) } },
                        valueRange = 0f..50f
                    )
                    ToggleRow(
                        title = "Disable Hexagon HMX (NHMX=0)",
                        checked = settings.customDisableHmx,
                        onCheckedChange = { v -> updateSettings { it.copy(customDisableHmx = v) } }
                    )
                    ToggleRow(
                        title = "Flash Attention",
                        checked = settings.customFlashAttention,
                        onCheckedChange = { v -> updateSettings { it.copy(customFlashAttention = v) } }
                    )
                    Text("Power Mode: ${settings.customPowerMode.envValue}", style = MaterialTheme.typography.labelSmall, color = LilTorchColors.Periwinkle)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            HexagonPowerMode.POWER_SAVER,
                            HexagonPowerMode.LOW_BALANCED,
                            HexagonPowerMode.BALANCED
                        ).forEach { pm ->
                            FilterChip(
                                selected = settings.customPowerMode == pm,
                                onClick = { updateSettings { it.copy(customPowerMode = pm) } },
                                label = { Text(pm.label.replace("_", " ")) }
                            )
                        }
                    }
                }
            }
        }

        // Sampling
        item {
            GlassCard(contentPadding = 14) {
                Text("Sampling Parameters", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                Text("Temperature: %.2f".format(settings.sampling.temperature), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.sampling.temperature,
                    onValueChange = { v -> updateSettings { it.copy(sampling = it.sampling.copy(temperature = v)) } },
                    valueRange = 0f..1.5f
                )
                Text("Top-P: %.2f".format(settings.sampling.topP), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.sampling.topP,
                    onValueChange = { v -> updateSettings { it.copy(sampling = it.sampling.copy(topP = v)) } },
                    valueRange = 0.1f..1.0f
                )
                Text("Max Tokens: ${settings.sampling.maxTokens}", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.sampling.maxTokens.toFloat(),
                    onValueChange = { v -> updateSettings { it.copy(sampling = it.sampling.copy(maxTokens = v.toInt())) } },
                    valueRange = 64f..2048f
                )
            }
        }

        // Thermal & Battery Policy
        item {
            GlassCard(contentPadding = 14) {
                Text("Thermal & Battery Policy (Experimental)", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "App-level guardrails only — never bypasses Android hardware thermal protections.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ToggleRow(
                    title = "Enable Thermal Guardrails",
                    checked = settings.thermalPolicy.enabled,
                    onCheckedChange = { v -> updateSettings { it.copy(thermalPolicy = it.thermalPolicy.copy(enabled = v)) } }
                )
                ToggleRow(
                    title = "Stop Inference in Background",
                    checked = settings.thermalPolicy.stopOnBackground,
                    onCheckedChange = { v -> updateSettings { it.copy(thermalPolicy = it.thermalPolicy.copy(stopOnBackground = v)) } }
                )
                Text("Pause Battery Temp: %.1f°C".format(settings.thermalPolicy.pauseBatteryTempC), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.thermalPolicy.pauseBatteryTempC,
                    onValueChange = { v -> updateSettings { it.copy(thermalPolicy = it.thermalPolicy.copy(pauseBatteryTempC = v)) } },
                    valueRange = 38f..45f
                )
                Text("Idle Model Unload: ${settings.idleUnloadMinutes} min", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.idleUnloadMinutes.toFloat(),
                    onValueChange = { v -> updateSettings { it.copy(idleUnloadMinutes = v.toInt()) } },
                    valueRange = 1f..30f
                )
            }
        }

        // Appearance
        item {
            GlassCard(contentPadding = 14) {
                Text("Appearance & Motion", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { updateSettings { it.copy(themeMode = mode) } },
                            label = { Text(mode.label) }
                        )
                    }
                }
                ToggleRow(
                    title = "Force Reduced Animations",
                    checked = settings.reducedMotionOverride,
                    onCheckedChange = { v -> updateSettings { it.copy(reducedMotionOverride = v) } }
                )
            }
        }

        // Attachment Limits & Storage
        item {
            GlassCard(contentPadding = 14) {
                Text("File Attachment Limits", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Attachments stay strictly on-device. No unrestricted storage permission is ever requested.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("Max files per message: ${settings.attachments.maxFilesPerMessage}", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.attachments.maxFilesPerMessage.toFloat(),
                    onValueChange = { v -> updateSettings { it.copy(attachments = it.attachments.copy(maxFilesPerMessage = v.toInt())) } },
                    valueRange = 1f..10f,
                    steps = 8
                )
                Text("Max single file size: ${settings.attachments.maxSingleFileSizeMb} MB", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.attachments.maxSingleFileSizeMb.toFloat(),
                    onValueChange = { v -> updateSettings { it.copy(attachments = it.attachments.copy(maxSingleFileSizeMb = v.toInt())) } },
                    valueRange = 1f..50f
                )
                Text("Max total size per message: ${settings.attachments.maxTotalSizeMb} MB", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = settings.attachments.maxTotalSizeMb.toFloat(),
                    onValueChange = { v -> updateSettings { it.copy(attachments = it.attachments.copy(maxTotalSizeMb = v.toInt())) } },
                    valueRange = 5f..100f
                )
                ToggleRow(
                    title = "Keep Attachments on Device by Default",
                    checked = settings.attachments.keepAttachmentsOnDevice,
                    onCheckedChange = { v -> updateSettings { it.copy(attachments = it.attachments.copy(keepAttachmentsOnDevice = v)) } }
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val freed = container.attachmentStorage.clearTempCache()
                            statusBanner = "Cleared %.2f MB of temporary attachment cache.".format(freed / (1024.0 * 1024.0))
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Clear Temporary Attachment Cache")
                }
            }
        }

        // Privacy, Conversations & Diagnostics Export
        item {
            GlassCard(contentPadding = 14) {
                Text("Privacy & Data", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "All inference runs offline locally. Loopback server (if active) binds strictly to 127.0.0.1 with a random per-session Bearer key.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { exportLauncher.launch("liltorch-diagnostics.json") },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LilTorchColors.Indigo),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Export Diagnostics")
                    }
                    OutlinedButton(
                        onClick = { showClearChatsDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Clear Chats", color = LilTorchColors.Rose)
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }

    if (showClearChatsDialog) {
        AlertDialog(
            onDismissRequest = { showClearChatsDialog = false },
            title = { Text("Delete All Conversations?") },
            text = { Text("This permanently deletes all local conversation history and stored attachments from LilTorch.") },
            confirmButton = {
                TextButton(onClick = {
                    showClearChatsDialog = false
                    scope.launch {
                        container.database.conversationDao().deleteAll()
                        container.attachmentStorage.clearAllAttachments()
                        container.documentIntelligence.clearAll()
                        statusBanner = "All local conversations, attachments, and document indexes deleted."
                    }
                }) {
                    Text("Delete All", color = LilTorchColors.Rose)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearChatsDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
