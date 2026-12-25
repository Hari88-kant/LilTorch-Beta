package dev.liltorch.mobile.ui.screens.dashboard

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.liltorch.mobile.LilTorchContainer
import dev.liltorch.mobile.domain.runtime.ReferenceBenchmarks
import dev.liltorch.mobile.ui.components.BenchmarkComparisonChart
import dev.liltorch.mobile.ui.components.GlassCard
import dev.liltorch.mobile.ui.components.MetricTile
import dev.liltorch.mobile.ui.components.SectionHeader
import dev.liltorch.mobile.ui.components.StatusPill
import dev.liltorch.mobile.ui.theme.LilTorchColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DashboardScreen(container: LilTorchContainer) {
    val scope = rememberCoroutineScope()
    val telemetry by container.telemetryMonitor.snapshot.collectAsState()
    val rationale by container.coordinator.lastRationale.collectAsState()
    val measuredEntities by container.database.benchmarkDao().observeMeasuredRuns().collectAsState(initial = emptyList())
    val measuredRuns = remember(measuredEntities) { measuredEntities.map { it.toDomain() } }

    var isBenchmarking by remember { mutableStateOf(false) }
    var benchmarkStatus by remember { mutableStateOf("") }
    var benchmarkError by remember { mutableStateOf<String?>(null) }

    // Lightweight 2-second foreground telemetry refresh (no background polling)
    LaunchedEffect(Unit) {
        while (true) {
            container.telemetryMonitor.refresh()
            delay(2_000)
        }
    }

    val usedRamGiB = (telemetry.totalRamBytes - telemetry.availableRamBytes) / 1_073_741_824.0
    val totalRamGiB = (telemetry.totalRamBytes / 1_073_741_824.0).coerceAtLeast(0.1)
    val ctxFraction = (telemetry.contextUsedTokens.toFloat() / telemetry.contextLimitTokens.coerceAtLeast(1)).coerceIn(0f, 1f)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Performance Dashboard",
                subtitle = "Live device telemetry vs Termux reference baselines",
                trailing = {
                    StatusPill(
                        label = telemetry.activeBackend?.shortLabel ?: "Idle",
                        color = if (telemetry.isModelLoaded) LilTorchColors.Emerald else LilTorchColors.Periwinkle
                    )
                }
            )
        }

        // Primary inference metrics
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile(
                    label = "Decode Speed",
                    value = if (telemetry.lastTps > 0) "%.1f".format(telemetry.lastTps) else "—",
                    detail = "tok/s (measured)",
                    accent = LilTorchColors.Emerald,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Prompt Speed",
                    value = if (telemetry.lastPromptTps > 0) "%.1f".format(telemetry.lastPromptTps) else "—",
                    detail = "tok/s (prefill)",
                    accent = LilTorchColors.Sky,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "TTFT",
                    value = if (telemetry.lastTtftMs > 0) "%.0f".format(telemetry.lastTtftMs) else "—",
                    detail = "ms first token",
                    accent = LilTorchColors.Periwinkle,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Memory, battery, thermal status
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile(
                    label = "Battery Temp",
                    value = telemetry.batteryTempC?.let { "%.1f°C".format(it) } ?: "N/A",
                    detail = "Not CPU/NPU temp",
                    accent = if ((telemetry.batteryTempC ?: 0f) >= 40f) LilTorchColors.Amber else LilTorchColors.Periwinkle,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Battery",
                    value = telemetry.batteryPercent?.let { "$it%" } ?: "N/A",
                    detail = if (telemetry.isCharging) "Charging" else "Discharging",
                    accent = if ((telemetry.batteryPercent ?: 100) <= 15) LilTorchColors.Rose else LilTorchColors.Emerald,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Thermal",
                    value = telemetry.thermalStatusLabel,
                    detail = "Android API",
                    accent = if ((telemetry.thermalStatusCode ?: 0) >= 2) LilTorchColors.Amber else LilTorchColors.Emerald,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // RAM & Context budget
        item {
            GlassCard(contentPadding = 14) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("System RAM Usage", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "%.2f / %.2f GiB".format(usedRamGiB, totalRamGiB),
                        style = MaterialTheme.typography.labelMedium,
                        color = LilTorchColors.Periwinkle
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (usedRamGiB / totalRamGiB).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = LilTorchColors.Indigo,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Context Window Budget", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${telemetry.contextUsedTokens} / ${telemetry.contextLimitTokens} tok",
                        style = MaterialTheme.typography.labelMedium,
                        color = LilTorchColors.Sky
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { ctxFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = LilTorchColors.Violet,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    "Adaptive Runtime: $rationale",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "CPU/NPU die temperatures: Unavailable without root (only battery temperature & Android thermal status are reported).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Run thermal-guarded correctness + benchmark
        item {
            GlassCard(contentPadding = 14) {
                Text("Correctness & Benchmark Check", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Starts only below 38°C battery temp; halts at 42°C, +3°C rise, Moderate+ thermal status, or ≤15% battery.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        scope.launch {
                            isBenchmarking = true
                            benchmarkError = null
                            benchmarkStatus = "Starting thermal-guarded suite..."
                            val res = container.coordinator.runCorrectnessSuite { benchmarkStatus = it }
                            isBenchmarking = false
                            res.onSuccess {
                                benchmarkStatus = "${it.backend.shortLabel}: ${it.details}" +
                                    (it.avgTokensPerSecond?.let { t -> " (%.1f tok/s)".format(t) } ?: "")
                            }.onFailure { err ->
                                benchmarkError = err.message
                            }
                        }
                    },
                    enabled = !isBenchmarking,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LilTorchColors.Indigo),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isBenchmarking) "Running..." else "Run Validation & Record APK Benchmark")
                }
                AnimatedVisibility(visible = benchmarkStatus.isNotBlank()) {
                    Text(
                        benchmarkStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = LilTorchColors.Periwinkle,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                AnimatedVisibility(visible = !benchmarkError.isNullOrBlank()) {
                    Text(
                        benchmarkError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LilTorchColors.Rose,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }

        // Comparison chart: Termux reference + real measured APK runs
        item {
            GlassCard(contentPadding = 16) {
                Text("Throughput Comparison", style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    "Termux reference baselines (Realme GT 6T, Qwen2.5-3B Q4_0, llama.cpp b13630) are NOT guaranteed APK speeds.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(14.dp))
                val combined = remember(measuredRuns) {
                    measuredRuns.take(4) + ReferenceBenchmarks.termuxRuns
                }
                BenchmarkComparisonChart(runs = combined)
            }
        }

        // Measured APK benchmark history
        item {
            GlassCard(contentPadding = 14) {
                Text("Measured APK Benchmark History", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(6.dp))
                if (measuredRuns.isEmpty()) {
                    Text(
                        "No APK benchmarks recorded yet. Import a model with staged b13630 binaries and run validation above.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    measuredRuns.take(10).forEach { run ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${run.backend.shortLabel} • ${run.hexagonPowerMode} (${run.cpuThreads}T)", style = MaterialTheme.typography.bodyMedium)
                                Text(run.notes, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                "%.2f tok/s".format(run.tokensPerSecond),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (run.correctnessPassed) LilTorchColors.Emerald else LilTorchColors.Rose
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}
