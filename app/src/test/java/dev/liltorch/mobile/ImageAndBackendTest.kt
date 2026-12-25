package dev.liltorch.mobile

import dev.liltorch.mobile.data.imageint.ReceiptParser
import dev.liltorch.mobile.domain.model.AppSettings
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.HardwareProfile
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.PerformanceMode
import dev.liltorch.mobile.domain.model.TelemetrySnapshot
import dev.liltorch.mobile.domain.runtime.AdaptiveRuntime
import dev.liltorch.mobile.domain.runtime.backends.ArmCpuFeatures
import dev.liltorch.mobile.domain.runtime.backends.BackendMaturityStatus
import dev.liltorch.mobile.domain.runtime.backends.DeviceCompatibilityDatabase
import dev.liltorch.mobile.domain.runtime.backends.MediaTekLiteRtLmBackend
import dev.liltorch.mobile.domain.runtime.backends.SocVendor
import dev.liltorch.mobile.domain.runtime.backends.SocVendorDetector
import dev.liltorch.mobile.domain.runtime.vision.VisionMemoryAdmission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageAndBackendTest {

    @Test
    fun parsesReceiptFieldsFromOcrText() {
        val text = """
            Fresh Mart Supermarket
            Invoice #4421
            Date: 24/12/2026
            Apples  120.00
            GST: ₹18.00
            Grand Total: ₹138.00
        """.trimIndent()
        val fields = ReceiptParser.parse(text)
        assertEquals("Fresh Mart Supermarket", fields.vendor)
        assertEquals("24/12/2026", fields.date)
        assertEquals("18.00", fields.tax)
        assertEquals("138.00", fields.total)
        assertEquals("₹", fields.currencySymbol)
    }

    @Test
    fun parsesArmCpuFeaturesForKleidiAiEligibility() {
        val cpuInfo = "Features : fp asimd evtstrm aes pmull sha1 sha2 crc32 asimddp i8mm\n"
        val f = ArmCpuFeatures.parseFromCpuInfo(cpuInfo)
        assertTrue(f.asimd)
        assertTrue(f.dotprod)
        assertTrue(f.i8mm)
        assertTrue(f.kleidiAiEligible)
    }

    @Test
    fun neverSelectsQualcommHexagonOnMediaTekDevice() {
        val dimensityHw = HardwareProfile(
            manufacturer = "vivo",
            model = "V2324",
            device = "dimensity9300",
            androidVersion = "15",
            sdkInt = 35,
            socModel = "MT6989",
            hardwareBoard = "mt6989",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            cpuCores = 8,
            cpuMaxFreqMhz = listOf(3250),
            totalRamBytes = 12L * 1024 * 1024 * 1024,
            availableRamBytes = 6L * 1024 * 1024 * 1024,
            totalStorageBytes = 256L * 1024 * 1024 * 1024,
            availableStorageBytes = 120L * 1024 * 1024 * 1024,
            gpuRendererLabel = "Immortalis-G720 MC12",
            openClLibraryPresent = true,
            cdsprpcLibraryPresent = false,
            adsprpcNodePresent = false,
            packagedServerPresent = true,
            hexagonHtpLibPresent = true,
            isPrimaryTargetDevice = false,
            nativeDirPath = "/data/app/lib/arm64"
        )
        assertEquals(SocVendor.MEDIATEK, SocVendorDetector.detect(dimensityHw))
        val decision = AdaptiveRuntime().selectExecutionConfig(
            settings = AppSettings(performanceMode = PerformanceMode.ADAPTIVE),
            hardware = dimensityHw,
            telemetry = TelemetrySnapshot(availableRamBytes = 6L * 1024 * 1024 * 1024),
            model = ModelRecord("m", "Q", "q.gguf", "/q.gguf", sizeBytes = 1_900_000_000L, importedAtMs = 1L),
            validationResults = emptyMap()
        )
        assertEquals(ExecutionBackend.CPU, decision.config.backend)
    }

    @Test
    fun mediaTekLiteRtLmRejectsGgufAndKeepsDimensityMarkedResearchOnly() {
        val backend = MediaTekLiteRtLmBackend()
        val gguf = ModelRecord("m1", "Qwen", "q.gguf", "/q.gguf", format = "GGUF", sizeBytes = 100L, importedAtMs = 1L)
        val litert = ModelRecord("m2", "Gemma", "g.litertlm", "/g.litertlm", format = "LITERTLM", sizeBytes = 100L, importedAtMs = 1L)
        assertFalse(backend.supportsModel(gguf))
        assertTrue(backend.supportsModel(litert))

        val dimensity = DeviceCompatibilityDatabase.entries.filter { it.vendor == SocVendor.MEDIATEK }
        assertTrue(dimensity.size >= 7) // 7300, 8300, 9000, 9200, 9300, 9400, 9500
        assertTrue(dimensity.all { it.status == BackendMaturityStatus.RESEARCH_ONLY })
    }

    @Test
    fun visionAdmissionRequiresUnloadingTextModelAndNeverAutoActivates() {
        val smol = VisionMemoryAdmission.candidates.first { it.id == "smolvlm_500m_q4" }
        val gemma = VisionMemoryAdmission.candidates.first { it.id == "gemma3_4b_mm_q4" }
        assertFalse(smol.autoActivate)
        assertFalse(gemma.autoActivate)

        val checkSmol = VisionMemoryAdmission.evaluateLoad(
            spec = smol,
            availableRamBytes = 2_500_000_000L,
            textModelCurrentlyLoaded = true,
            textModelBytes = 1_997_000_000L
        )
        assertTrue(checkSmol.canLoad)
        assertTrue(checkSmol.mustUnloadTextModelFirst)

        val checkGemma = VisionMemoryAdmission.evaluateLoad(
            spec = gemma,
            availableRamBytes = 2_000_000_000L,
            textModelCurrentlyLoaded = true,
            textModelBytes = 1_997_000_000L
        )
        assertFalse(checkGemma.canLoad)
        assertNotNull(checkGemma.reason)
    }
}
