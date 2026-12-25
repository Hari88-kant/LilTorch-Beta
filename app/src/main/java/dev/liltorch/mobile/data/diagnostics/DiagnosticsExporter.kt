package dev.liltorch.mobile.data.diagnostics

import dev.liltorch.mobile.BuildConfig
import dev.liltorch.mobile.domain.model.BackendValidationResult
import dev.liltorch.mobile.domain.model.BenchmarkRun
import dev.liltorch.mobile.domain.model.HardwareProfile
import dev.liltorch.mobile.domain.model.TelemetrySnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class DiagnosticBundle(
    val appName: String = "LilTorch Mobile",
    val appVersion: String = BuildConfig.VERSION_NAME,
    val llamaCppTag: String = BuildConfig.LLAMA_CPP_TAG,
    val llamaCppCommit: String = BuildConfig.LLAMA_CPP_COMMIT,
    val jniBuildEnabled: Boolean = BuildConfig.JNI_BUILD_ENABLED,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val privacyNotice: String = "Contains hardware, thermal, backend validation, and benchmark metrics only. Zero prompts, responses, or conversation content.",
    val hardware: HardwareProfile?,
    val latestTelemetry: TelemetrySnapshot,
    val validationResults: List<BackendValidationResult>,
    val measuredApkBenchmarks: List<BenchmarkRun>
)

object DiagnosticsExporter {
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun exportJson(
        hardware: HardwareProfile?,
        telemetry: TelemetrySnapshot,
        validations: List<BackendValidationResult>,
        measuredRuns: List<BenchmarkRun>
    ): String {
        val bundle = DiagnosticBundle(
            hardware = hardware,
            latestTelemetry = telemetry,
            validationResults = validations,
            measuredApkBenchmarks = measuredRuns.filter { !it.isReferenceTermux }
        )
        return prettyJson.encodeToString(bundle)
    }
}
