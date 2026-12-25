package dev.liltorch.mobile.domain.runtime.vision

import kotlinx.serialization.Serializable

@Serializable
enum class VisionMode {
    OCR_TEXT_PIPELINE, // Active today with Qwen2.5-3B-Instruct (text-only) + bundled ML Kit OCR
    NATIVE_MTMD_VISION // Future/optional separate multimodal VLM + projector via libmtmd
}

@Serializable
data class VisionCandidateSpec(
    val id: String,
    val displayName: String,
    val license: String,
    val quantization: String,
    val modelSizeGiB: Double,
    val projectorSizeGiB: Double,
    val estimatedTotalRamGiB: Double,
    val npuAssumptionWarning: String,
    val fits8GbPhoneWithTextUnloaded: Boolean,
    val autoActivate: Boolean = false, // NEVER auto-activate untested VLMs
    val evaluationStatus: String
)

data class VisionMemoryAdmissionResult(
    val canLoad: Boolean,
    val mustUnloadTextModelFirst: Boolean,
    val requiredBytes: Long,
    val availableBytes: Long,
    val reason: String
)

/**
 * Memory admission guard preventing simultaneous large text + vision model residency.
 * Always requires unloading Qwen2.5-3B before loading any optional vision model.
 */
object VisionMemoryAdmission {

    val candidates: List<VisionCandidateSpec> = listOf(
        VisionCandidateSpec(
            id = "smolvlm_500m_q4",
            displayName = "SmolVLM-500M-Instruct (GGUF + mmproj)",
            license = "Apache 2.0",
            quantization = "Q4_K_M / Q8_0 mmproj",
            modelSizeGiB = 0.45,
            projectorSizeGiB = 0.19,
            estimatedTotalRamGiB = 1.6,
            npuAssumptionWarning = "Vision encoder/projector ops are NOT assumed supported on Hexagon or NeuroPilot NPU; default to CPU/GPU testing.",
            fits8GbPhoneWithTextUnloaded = true,
            autoActivate = false,
            evaluationStatus = "Best lightweight candidate for future libmtmd evaluation (untested on RMX3853)."
        ),
        VisionCandidateSpec(
            id = "gemma3_4b_mm_q4",
            displayName = "Gemma 3 4B IT Multimodal (GGUF + mmproj)",
            license = "Gemma Terms of Use",
            quantization = "Q4_0 / F16 mmproj",
            modelSizeGiB = 2.5,
            projectorSizeGiB = 0.85,
            estimatedTotalRamGiB = 5.4,
            npuAssumptionWarning = "Requires >5 GiB working RAM; high OOM risk on 8 GB phones alongside Android 16 UI.",
            fits8GbPhoneWithTextUnloaded = false,
            autoActivate = false,
            evaluationStatus = "Not recommended for 8 GB target device without aggressive memory trimming."
        )
    )

    fun evaluateLoad(
        spec: VisionCandidateSpec,
        availableRamBytes: Long,
        textModelCurrentlyLoaded: Boolean,
        textModelBytes: Long
    ): VisionMemoryAdmissionResult {
        val requiredBytes = (spec.estimatedTotalRamGiB * 1024.0 * 1024.0 * 1024.0).toLong()
        val projectedAvailable = if (textModelCurrentlyLoaded) {
            availableRamBytes + (textModelBytes * 0.85).toLong()
        } else {
            availableRamBytes
        }
        return when {
            !spec.autoActivate && projectedAvailable < requiredBytes -> VisionMemoryAdmissionResult(
                canLoad = false,
                mustUnloadTextModelFirst = textModelCurrentlyLoaded,
                requiredBytes = requiredBytes,
                availableBytes = availableRamBytes,
                reason = "Insufficient RAM for ${spec.displayName}: need ~%.2f GiB, projected free ~%.2f GiB."
                    .format(spec.estimatedTotalRamGiB, projectedAvailable / 1_073_741_824.0)
            )
            textModelCurrentlyLoaded -> VisionMemoryAdmissionResult(
                canLoad = true,
                mustUnloadTextModelFirst = true,
                requiredBytes = requiredBytes,
                availableBytes = availableRamBytes,
                reason = "Text model must be unloaded before loading ${spec.displayName} (never keep both resident)."
            )
            else -> VisionMemoryAdmissionResult(
                canLoad = true,
                mustUnloadTextModelFirst = false,
                requiredBytes = requiredBytes,
                availableBytes = availableRamBytes,
                reason = "Memory check passed for ${spec.displayName} (manual opt-in required; not auto-activated)."
            )
        }
    }
}

/**
 * Optional future interface for `llama.cpp libmtmd` multimodal projector inference.
 * Not activated automatically until validated against physical-device output & memory limits.
 */
interface VisionModelBackend {
    val isActivated: Boolean
    val activeSpec: VisionCandidateSpec?
    suspend fun load(spec: VisionCandidateSpec, modelPath: String, projectorPath: String): Result<Unit>
    suspend fun analyzeImage(imagePath: String, prompt: String): Result<String>
    suspend fun unload()
}
