package dev.liltorch.mobile.domain.runtime.backends

import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.ExecutionConfig
import dev.liltorch.mobile.domain.model.HardwareProfile
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.SamplingSettings
import dev.liltorch.mobile.domain.runtime.EngineStreamEvent
import dev.liltorch.mobile.domain.runtime.InferenceEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable

@Serializable
enum class SocVendor(val label: String) {
    QUALCOMM("Qualcomm Snapdragon"),
    MEDIATEK("MediaTek Dimensity"),
    SAMSUNG("Samsung Exynos"),
    GOOGLE("Google Tensor"),
    UNKNOWN("Generic ARM64")
}

@Serializable
enum class BackendMaturityStatus(val label: String) {
    VALIDATED_PHYSICAL("Validated (APK)"),
    REFERENCE_TERMUX("Termux Reference"),
    CANDIDATE_UNVERIFIED("Unverified Candidate"),
    NOT_AVAILABLE("Unavailable"),
    RESEARCH_ONLY("Research / Evaluation")
}

@Serializable
data class ArmCpuFeatures(
    val asimd: Boolean = false,
    val dotprod: Boolean = false,
    val i8mm: Boolean = false,
    val fp16: Boolean = false,
    val sve: Boolean = false,
    val kleidiAiEligible: Boolean = false,
    val rawFlagsSummary: String = ""
) {
    companion object {
        fun parseFromCpuInfo(cpuInfoText: String): ArmCpuFeatures {
            val line = cpuInfoText.lineSequence()
                .firstOrNull { it.startsWith("Features", ignoreCase = true) }
                ?.substringAfter(":")
                ?.lowercase()
                .orEmpty()
            val tokens = line.split(Regex("""\s+""")).filter { it.isNotBlank() }.toSet()
            val asimd = "asimd" in tokens || "neon" in tokens
            val dotprod = "asimddp" in tokens
            val i8mm = "i8mm" in tokens
            val fp16 = "asimdhp" in tokens || "fphp" in tokens
            val sve = "sve" in tokens
            // KleidiAI ARM64 kernels leverage dotprod / i8mm when detected at runtime
            val kleidi = asimd && (dotprod || i8mm)
            return ArmCpuFeatures(
                asimd = asimd,
                dotprod = dotprod,
                i8mm = i8mm,
                fp16 = fp16,
                sve = sve,
                kleidiAiEligible = kleidi,
                rawFlagsSummary = listOfNotNull(
                    "ASIMD".takeIf { asimd },
                    "DOTPROD".takeIf { dotprod },
                    "I8MM".takeIf { i8mm },
                    "FP16".takeIf { fp16 },
                    "SVE".takeIf { sve }
                ).joinToString(" • ").ifEmpty { "Baseline ARM64" }
            )
        }
    }
}

@Serializable
data class BackendCapability(
    val backendId: String,
    val displayName: String,
    val vendorScope: String,
    val maturity: BackendMaturityStatus,
    val supportedFormats: List<String>,
    val isAvailableOnDevice: Boolean,
    val isValidatedInApk: Boolean,
    val activeNow: Boolean = false,
    val reason: String,
    val diagnostics: String = ""
)

/**
 * Modular cross-platform backend contract implemented by CPU, OpenCL, Hexagon, Vulkan,
 * and MediaTek LiteRT-LM backends.
 */
interface InferenceBackend {
    val backendId: String
    val displayName: String

    fun probeCapability(
        hardware: HardwareProfile?,
        cpuFeatures: ArmCpuFeatures,
        vulkanSupported: Boolean,
        isValidatedInApk: Boolean
    ): BackendCapability

    fun supportsModel(model: ModelRecord): Boolean

    suspend fun load(
        model: ModelRecord,
        config: ExecutionConfig,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<Unit>

    fun streamGenerate(
        messages: List<ChatMessage>,
        sampling: SamplingSettings,
        config: ExecutionConfig
    ): Flow<EngineStreamEvent>

    fun cancel()

    fun diagnostics(): String

    suspend fun release()
}

object SocVendorDetector {
    fun detect(hardware: HardwareProfile?): SocVendor {
        if (hardware == null) return SocVendor.UNKNOWN
        val sig = "${hardware.socModel} ${hardware.hardwareBoard} ${hardware.manufacturer} ${hardware.gpuRendererLabel}".lowercase()
        return when {
            sig.contains("sm7") || sig.contains("sm8") || sig.contains("sm6") ||
                sig.contains("snapdragon") || sig.contains("qcom") || sig.contains("adreno") -> SocVendor.QUALCOMM
            sig.contains("mt6") || sig.contains("dimensity") || sig.contains("mediatek") ||
                sig.contains("immortalis") || sig.contains("mali-g") -> SocVendor.MEDIATEK
            sig.contains("exynos") -> SocVendor.SAMSUNG
            sig.contains("tensor") -> SocVendor.GOOGLE
            else -> SocVendor.UNKNOWN
        }
    }
}

/**
 * Phase A: Portable ARM64 llama.cpp CPU backend (always available fallback).
 * Uses runtime-detected ARM optimizations; never requires unsupported instructions.
 */
class ArmCpuBackend(private val engine: InferenceEngine) : InferenceBackend {
    override val backendId = "arm_cpu"
    override val displayName = "ArmCpuBackend (llama.cpp ARM64)"

    override fun probeCapability(
        hardware: HardwareProfile?,
        cpuFeatures: ArmCpuFeatures,
        vulkanSupported: Boolean,
        isValidatedInApk: Boolean
    ): BackendCapability {
        val kleidiNote = if (cpuFeatures.kleidiAiEligible) "KleidiAI-eligible (runtime detected)" else "Portable NEON path"
        return BackendCapability(
            backendId = backendId,
            displayName = displayName,
            vendorScope = "All ARM64 Android",
            maturity = if (isValidatedInApk) BackendMaturityStatus.VALIDATED_PHYSICAL else BackendMaturityStatus.REFERENCE_TERMUX,
            supportedFormats = listOf("GGUF"),
            isAvailableOnDevice = true,
            isValidatedInApk = isValidatedInApk,
            reason = "$kleidiNote • ${cpuFeatures.rawFlagsSummary}",
            diagnostics = "4-thread baseline recommended on SM7675 (9.27 tok/s Termux ref)."
        )
    }

    override fun supportsModel(model: ModelRecord): Boolean = model.format.equals("GGUF", ignoreCase = true)

    override suspend fun load(model: ModelRecord, config: ExecutionConfig, onProgress: (Float, String) -> Unit): Result<Unit> =
        engine.loadModel(model, config.copy(backend = ExecutionBackend.CPU, gpuLayers = 0, flashAttention = false), onProgress).map { }

    override fun streamGenerate(messages: List<ChatMessage>, sampling: SamplingSettings, config: ExecutionConfig): Flow<EngineStreamEvent> =
        engine.streamChat(messages, sampling, config)

    override fun cancel() = engine.cancelGeneration()

    override fun diagnostics(): String = engine.currentState().detail

    override suspend fun release() = engine.unloadModel()
}

/**
 * Preserved Qualcomm Adreno OpenCL backend (never applied to MediaTek devices).
 */
class SnapdragonOpenClBackend(private val engine: InferenceEngine) : InferenceBackend {
    override val backendId = "snapdragon_opencl"
    override val displayName = "SnapdragonOpenClBackend (GPUOpenCL)"

    override fun probeCapability(
        hardware: HardwareProfile?,
        cpuFeatures: ArmCpuFeatures,
        vulkanSupported: Boolean,
        isValidatedInApk: Boolean
    ): BackendCapability {
        val isQualcomm = SocVendorDetector.detect(hardware) == SocVendor.QUALCOMM
        val avail = isQualcomm && (hardware?.openClLibraryPresent == true)
        return BackendCapability(
            backendId = backendId,
            displayName = displayName,
            vendorScope = "Qualcomm Adreno only",
            maturity = when {
                !isQualcomm -> BackendMaturityStatus.NOT_AVAILABLE
                isValidatedInApk -> BackendMaturityStatus.VALIDATED_PHYSICAL
                avail -> BackendMaturityStatus.REFERENCE_TERMUX
                else -> BackendMaturityStatus.NOT_AVAILABLE
            },
            supportedFormats = listOf("GGUF"),
            isAvailableOnDevice = avail,
            isValidatedInApk = isValidatedInApk,
            reason = when {
                !isQualcomm -> "Disabled: non-Qualcomm SoC detected."
                !avail -> "libOpenCL.so not accessible."
                else -> "GPUOpenCL available (13.33 tok/s Termux ref full offload)."
            }
        )
    }

    override fun supportsModel(model: ModelRecord): Boolean = model.format.equals("GGUF", ignoreCase = true)

    override suspend fun load(model: ModelRecord, config: ExecutionConfig, onProgress: (Float, String) -> Unit): Result<Unit> =
        engine.loadModel(model, config.copy(backend = ExecutionBackend.GPU_OPENCL), onProgress).map { }

    override fun streamGenerate(messages: List<ChatMessage>, sampling: SamplingSettings, config: ExecutionConfig): Flow<EngineStreamEvent> =
        engine.streamChat(messages, sampling, config)

    override fun cancel() = engine.cancelGeneration()

    override fun diagnostics(): String = engine.currentState().detail

    override suspend fun release() = engine.unloadModel()
}

/**
 * Preserved validated Qualcomm Hexagon NPU backend (`llama.cpp b13630`):
 * HTP0, GGML_HEXAGON_NHMX=0, Flash Attention on, 2 CPU threads, OPPOLL=0,
 * low_balanced (Efficiency) / balanced (Performance).
 * STRICTLY gated off on non-Qualcomm / MediaTek devices.
 */
class SnapdragonHexagonBackend(private val engine: InferenceEngine) : InferenceBackend {
    override val backendId = "snapdragon_hexagon"
    override val displayName = "SnapdragonHexagonBackend (HTP0)"

    override fun probeCapability(
        hardware: HardwareProfile?,
        cpuFeatures: ArmCpuFeatures,
        vulkanSupported: Boolean,
        isValidatedInApk: Boolean
    ): BackendCapability {
        val isQualcomm = SocVendorDetector.detect(hardware) == SocVendor.QUALCOMM
        val avail = isQualcomm && (hardware?.hexagonHtpLibPresent == true) && (hardware.cdsprpcLibraryPresent)
        return BackendCapability(
            backendId = backendId,
            displayName = displayName,
            vendorScope = "Qualcomm Hexagon only",
            maturity = when {
                !isQualcomm -> BackendMaturityStatus.NOT_AVAILABLE
                isValidatedInApk -> BackendMaturityStatus.VALIDATED_PHYSICAL
                avail -> BackendMaturityStatus.REFERENCE_TERMUX
                else -> BackendMaturityStatus.NOT_AVAILABLE
            },
            supportedFormats = listOf("GGUF"),
            isAvailableOnDevice = avail,
            isValidatedInApk = isValidatedInApk,
            reason = when {
                !isQualcomm -> "Blocked: Qualcomm Hexagon settings are never applied to MediaTek/non-Qualcomm SoCs."
                !avail -> "Missing HTP or FastRPC library in APK sandbox."
                else -> "HTP0 • NHMX=0 • FA on • 2T • Poll 0 (20.77–23.82 tok/s Termux ref; validate in APK)."
            }
        )
    }

    override fun supportsModel(model: ModelRecord): Boolean = model.format.equals("GGUF", ignoreCase = true)

    override suspend fun load(model: ModelRecord, config: ExecutionConfig, onProgress: (Float, String) -> Unit): Result<Unit> =
        engine.loadModel(
            model,
            config.copy(
                backend = ExecutionBackend.NPU_HEXAGON,
                disableHexagonHmx = true,
                flashAttention = true,
                cpuThreads = 2,
                hexagonOpPoll = 0,
                gpuLayers = 99
            ),
            onProgress
        ).map { }

    override fun streamGenerate(messages: List<ChatMessage>, sampling: SamplingSettings, config: ExecutionConfig): Flow<EngineStreamEvent> =
        engine.streamChat(messages, sampling, config)

    override fun cancel() = engine.cancelGeneration()

    override fun diagnostics(): String = engine.currentState().detail

    override suspend fun release() = engine.unloadModel()
}

/**
 * Phase B: Portable Vulkan GPU backend candidate (relevant for MediaTek Mali/Immortalis & others).
 * Requires physical-device output validation and CPU comparison before enabling as default.
 */
class VulkanGpuBackend : InferenceBackend {
    override val backendId = "vulkan_gpu"
    override val displayName = "VulkanGpuBackend (Evaluation)"

    override fun probeCapability(
        hardware: HardwareProfile?,
        cpuFeatures: ArmCpuFeatures,
        vulkanSupported: Boolean,
        isValidatedInApk: Boolean
    ): BackendCapability {
        return BackendCapability(
            backendId = backendId,
            displayName = displayName,
            vendorScope = "Vulkan 1.2+ GPUs (MediaTek / Qualcomm / Exynos)",
            maturity = if (vulkanSupported) BackendMaturityStatus.CANDIDATE_UNVERIFIED else BackendMaturityStatus.NOT_AVAILABLE,
            supportedFormats = listOf("GGUF"),
            isAvailableOnDevice = false, // Requires Vulkan-compiled llama.cpp binary + output validation
            isValidatedInApk = false,
            reason = if (vulkanSupported) {
                "Device supports Vulkan feature level, but llama.cpp b13630 Snapdragon release does not bundle libggml-vulkan.so. Evaluate separately & benchmark vs CPU."
            } else {
                "Hardware Vulkan support not detected."
            }
        )
    }

    override fun supportsModel(model: ModelRecord): Boolean = model.format.equals("GGUF", ignoreCase = true)

    override suspend fun load(model: ModelRecord, config: ExecutionConfig, onProgress: (Float, String) -> Unit): Result<Unit> =
        Result.failure(UnsupportedOperationException("Vulkan backend is not bundled or validated in this APK build. Use ArmCpuBackend."))

    override fun streamGenerate(messages: List<ChatMessage>, sampling: SamplingSettings, config: ExecutionConfig): Flow<EngineStreamEvent> =
        flowOf(EngineStreamEvent.Error("Vulkan backend unavailable; fallback to CPU."))

    override fun cancel() {}

    override fun diagnostics(): String = "Candidate evaluation only (no libggml-vulkan.so bundled in b13630 Snapdragon archive)."

    override suspend fun release() {}
}

/**
 * Phase C: MediaTek NPU integration slot via official Google LiteRT-LM + MediaTek NeuroPilot.
 * Official references:
 * - https://developers.google.com/edge/litert/next/mediatek
 * - https://developers.google.com/edge/litert/next/litert_lm_npu
 *
 * IMPORTANT:
 * - Treats `.litertlm` and `.gguf` as DISTINCT model formats (GGUF cannot execute directly on MediaTek NPU).
 * - Does NOT use deprecated/inconsistent NNAPI as primary integration.
 * - Never falsely reports NPU as active on untested MediaTek processors.
 */
class MediaTekLiteRtLmBackend : InferenceBackend {
    override val backendId = "mediatek_litert_lm"
    override val displayName = "MediaTekLiteRtLmBackend (NeuroPilot)"

    override fun probeCapability(
        hardware: HardwareProfile?,
        cpuFeatures: ArmCpuFeatures,
        vulkanSupported: Boolean,
        isValidatedInApk: Boolean
    ): BackendCapability {
        val isMediaTek = SocVendorDetector.detect(hardware) == SocVendor.MEDIATEK
        val socEntry = hardware?.socModel?.let { DeviceCompatibilityDatabase.findMediaTekEntry(it) }
        val note = when {
            !isMediaTek -> "Inactive on non-MediaTek SoC."
            socEntry != null -> "${socEntry.marketingName}: ${socEntry.status.label}. Requires SoC-specific .litertlm model & NeuroPilot runtime SDK."
            else -> "MediaTek SoC detected (${hardware?.socModel}). Requires official LiteRT-LM + NeuroPilot validation."
        }
        return BackendCapability(
            backendId = backendId,
            displayName = displayName,
            vendorScope = "MediaTek Dimensity (7300–9500 eval)",
            maturity = BackendMaturityStatus.RESEARCH_ONLY,
            supportedFormats = listOf("LITERTLM"), // Distinct from GGUF!
            isAvailableOnDevice = false,
            isValidatedInApk = false,
            activeNow = false,
            reason = note,
            diagnostics = "GGUF is NOT executable directly on MediaTek NPU; NNAPI intentionally excluded."
        )
    }

    override fun supportsModel(model: ModelRecord): Boolean =
        model.format.equals("LITERTLM", ignoreCase = true) || model.fileName.endsWith(".litertlm", ignoreCase = true)

    override suspend fun load(model: ModelRecord, config: ExecutionConfig, onProgress: (Float, String) -> Unit): Result<Unit> {
        if (!supportsModel(model)) {
            return Result.failure(
                IllegalArgumentException(
                    "Format mismatch: MediaTek NPU (LiteRT-LM) requires a SoC-specific .litertlm bundle, not ${model.format}."
                )
            )
        }
        return Result.failure(
            UnsupportedOperationException(
                "MediaTek LiteRT-LM / NeuroPilot vendor runtime is not bundled or validated on physical hardware in this build."
            )
        )
    }

    override fun streamGenerate(messages: List<ChatMessage>, sampling: SamplingSettings, config: ExecutionConfig): Flow<EngineStreamEvent> =
        flowOf(EngineStreamEvent.Error("MediaTek LiteRT-LM NPU backend not validated in this build."))

    override fun cancel() {}

    override fun diagnostics(): String = "Evaluation slot (Google LiteRT-LM + MediaTek NeuroPilot; no NNAPI)."

    override suspend fun release() {}
}
