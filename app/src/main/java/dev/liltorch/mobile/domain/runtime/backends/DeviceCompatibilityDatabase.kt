package dev.liltorch.mobile.domain.runtime.backends

import kotlinx.serialization.Serializable

@Serializable
data class DeviceCompatibilityEntry(
    val socCode: String,
    val marketingName: String,
    val vendor: SocVendor,
    val status: BackendMaturityStatus,
    val bestValidatedBackend: String,
    val npuFormat: String,
    val notes: String
)

/**
 * Evidence-backed device compatibility database.
 * NEVER marks untested MediaTek or Qualcomm processors as fully supported.
 */
object DeviceCompatibilityDatabase {

    val entries: List<DeviceCompatibilityEntry> = listOf(
        DeviceCompatibilityEntry(
            socCode = "SM7675",
            marketingName = "Snapdragon 7+ Gen 3 (Realme GT 6T / RMX3853)",
            vendor = SocVendor.QUALCOMM,
            status = BackendMaturityStatus.REFERENCE_TERMUX,
            bestValidatedBackend = "Hexagon HTP0 (NHMX=0, FA on, 2T, poll 0)",
            npuFormat = "GGUF (llama.cpp b13630)",
            notes = "Termux ref: 20.77 tok/s low_balanced, 23.82 tok/s balanced, 13.33 tok/s OpenCL, 9.27 tok/s CPU 4T. Standalone APK sandbox validation pending on physical phone."
        ),
        DeviceCompatibilityEntry(
            socCode = "MT6878",
            marketingName = "MediaTek Dimensity 7300",
            vendor = SocVendor.MEDIATEK,
            status = BackendMaturityStatus.RESEARCH_ONLY,
            bestValidatedBackend = "ArmCpuBackend (fallback)",
            npuFormat = ".litertlm (NeuroPilot eval)",
            notes = "Untested. Check SoC-specific LiteRT-LM model availability & Vulkan driver stability before enabling GPU/NPU."
        ),
        DeviceCompatibilityEntry(
            socCode = "MT6897",
            marketingName = "MediaTek Dimensity 8300",
            vendor = SocVendor.MEDIATEK,
            status = BackendMaturityStatus.RESEARCH_ONLY,
            bestValidatedBackend = "ArmCpuBackend (fallback)",
            npuFormat = ".litertlm (NeuroPilot eval)",
            notes = "Untested. Requires physical-device Vulkan vs CPU benchmark and NeuroPilot SDK licensing check."
        ),
        DeviceCompatibilityEntry(
            socCode = "MT6983",
            marketingName = "MediaTek Dimensity 9000",
            vendor = SocVendor.MEDIATEK,
            status = BackendMaturityStatus.RESEARCH_ONLY,
            bestValidatedBackend = "ArmCpuBackend (fallback)",
            npuFormat = ".litertlm (NeuroPilot eval)",
            notes = "Untested. Older APU generation; verify current LiteRT-LM NPU support matrix."
        ),
        DeviceCompatibilityEntry(
            socCode = "MT6985",
            marketingName = "MediaTek Dimensity 9200",
            vendor = SocVendor.MEDIATEK,
            status = BackendMaturityStatus.RESEARCH_ONLY,
            bestValidatedBackend = "ArmCpuBackend (fallback)",
            npuFormat = ".litertlm (NeuroPilot eval)",
            notes = "Untested. Verify Immortalis-G715 Vulkan driver stability and NeuroPilot compatibility."
        ),
        DeviceCompatibilityEntry(
            socCode = "MT6989",
            marketingName = "MediaTek Dimensity 9300",
            vendor = SocVendor.MEDIATEK,
            status = BackendMaturityStatus.RESEARCH_ONLY,
            bestValidatedBackend = "ArmCpuBackend (fallback)",
            npuFormat = ".litertlm (NeuroPilot eval)",
            notes = "Untested. Priority future target for Google LiteRT-LM + NeuroPilot NPU evaluation."
        ),
        DeviceCompatibilityEntry(
            socCode = "MT6991",
            marketingName = "MediaTek Dimensity 9400",
            vendor = SocVendor.MEDIATEK,
            status = BackendMaturityStatus.RESEARCH_ONLY,
            bestValidatedBackend = "ArmCpuBackend (fallback)",
            npuFormat = ".litertlm (NeuroPilot eval)",
            notes = "Untested. Priority future target for Google LiteRT-LM + NeuroPilot NPU evaluation."
        ),
        DeviceCompatibilityEntry(
            socCode = "MT6993",
            marketingName = "MediaTek Dimensity 9500",
            vendor = SocVendor.MEDIATEK,
            status = BackendMaturityStatus.RESEARCH_ONLY,
            bestValidatedBackend = "ArmCpuBackend (fallback)",
            npuFormat = ".litertlm (NeuroPilot eval)",
            notes = "Untested. Future target pending SDK/model bundle availability and physical device testing."
        )
    )

    fun findMediaTekEntry(socModel: String): DeviceCompatibilityEntry? {
        val lower = socModel.lowercase()
        return entries.firstOrNull { entry ->
            entry.vendor == SocVendor.MEDIATEK &&
                (lower.contains(entry.socCode.lowercase()) ||
                    lower.contains(entry.marketingName.substringAfter("MediaTek ").lowercase()))
        }
    }
}
