package dev.liltorch.mobile

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.pm.PackageManager
import androidx.lifecycle.ProcessLifecycleOwner
import dev.liltorch.mobile.data.attachment.AttachmentProcessor
import dev.liltorch.mobile.data.attachment.AttachmentStorageManager
import dev.liltorch.mobile.data.docint.DocumentIndexStore
import dev.liltorch.mobile.data.docint.DocumentIntelligenceEngine
import dev.liltorch.mobile.data.imageint.ImageIntelligenceEngine
import dev.liltorch.mobile.data.local.LilTorchDatabase
import dev.liltorch.mobile.data.preferences.SettingsStore
import dev.liltorch.mobile.data.storage.LocalModelRepository
import dev.liltorch.mobile.domain.model.BackendValidationResult
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.HardwareProfile
import dev.liltorch.mobile.domain.runtime.AdaptiveRuntime
import dev.liltorch.mobile.domain.runtime.InferenceEngine
import dev.liltorch.mobile.domain.runtime.backends.ArmCpuBackend
import dev.liltorch.mobile.domain.runtime.backends.ArmCpuFeatures
import dev.liltorch.mobile.domain.runtime.backends.InferenceBackend
import dev.liltorch.mobile.domain.runtime.backends.MediaTekLiteRtLmBackend
import dev.liltorch.mobile.domain.runtime.backends.SnapdragonHexagonBackend
import dev.liltorch.mobile.domain.runtime.backends.SnapdragonOpenClBackend
import dev.liltorch.mobile.domain.runtime.backends.VulkanGpuBackend
import dev.liltorch.mobile.engine.CompositeInferenceEngine
import dev.liltorch.mobile.engine.InferenceCoordinator
import dev.liltorch.mobile.monitor.HardwareInspector
import dev.liltorch.mobile.monitor.ThermalBatteryMonitor
import dev.liltorch.mobile.service.LifecycleGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Manual lightweight service locator (avoids unnecessary Hilt/Dagger overhead on mobile).
 */
class LilTorchContainer(application: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database = LilTorchDatabase.get(application)
    val settingsStore = SettingsStore(application)
    val modelRepository = LocalModelRepository(application, database.modelDao())
    val attachmentStorage = AttachmentStorageManager(application)
    val attachmentProcessor = AttachmentProcessor(application, attachmentStorage)
    val documentIndexStore = DocumentIndexStore(application)
    val documentIntelligence = DocumentIntelligenceEngine(documentIndexStore)
    val imageIntelligence = ImageIntelligenceEngine()
    val adaptiveRuntime = AdaptiveRuntime()
    val inferenceEngine: InferenceEngine = CompositeInferenceEngine(application)
    val telemetryMonitor = ThermalBatteryMonitor(application)

    val vulkanSupported: Boolean = application.packageManager.hasSystemFeature(
        PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL
    )

    val crossPlatformBackends: List<InferenceBackend> = listOf(
        ArmCpuBackend(inferenceEngine),
        SnapdragonOpenClBackend(inferenceEngine),
        SnapdragonHexagonBackend(inferenceEngine),
        VulkanGpuBackend(),
        MediaTekLiteRtLmBackend()
    )

    private val _cpuFeatures = MutableStateFlow(ArmCpuFeatures())
    val cpuFeatures: StateFlow<ArmCpuFeatures> = _cpuFeatures.asStateFlow()

    private val _hardwareProfile = MutableStateFlow<HardwareProfile?>(null)
    val hardwareProfile: StateFlow<HardwareProfile?> = _hardwareProfile.asStateFlow()

    private val _validationResults = MutableStateFlow<Map<ExecutionBackend, BackendValidationResult>>(emptyMap())
    val validationResults: StateFlow<Map<ExecutionBackend, BackendValidationResult>> = _validationResults.asStateFlow()

    private val _detectedDevices = MutableStateFlow<List<String>>(emptyList())
    val detectedDevices: StateFlow<List<String>> = _detectedDevices.asStateFlow()

    val coordinator = InferenceCoordinator(
        engine = inferenceEngine,
        adaptiveRuntime = adaptiveRuntime,
        settingsStore = settingsStore,
        modelDao = database.modelDao(),
        benchmarkDao = database.benchmarkDao(),
        telemetryMonitor = telemetryMonitor,
        hardwareFlow = hardwareProfile,
        validationFlow = validationResults,
        onRecordValidation = { recordValidation(it) }
    )

    val lifecycleGuard = LifecycleGuard(
        scope = appScope,
        shouldStopOnBackground = { settingsStore.current().thermalPolicy.stopOnBackground },
        getIdleUnloadMinutes = { settingsStore.current().idleUnloadMinutes },
        onCancelActiveGeneration = { inferenceEngine.cancelGeneration() },
        onUnloadModel = {
            if (inferenceEngine.currentState().isLoaded) {
                coordinator.unloadModel()
            }
        }
    )

    init {
        telemetryMonitor.startThermalListener()
        appScope.launch(Dispatchers.IO) {
            attachmentStorage.cleanupStaleTempFiles(settingsStore.current().attachments.tempRetentionHours)
            _cpuFeatures.value = runCatching {
                ArmCpuFeatures.parseFromCpuInfo(File("/proc/cpuinfo").readText())
            }.getOrDefault(ArmCpuFeatures())
            _hardwareProfile.value = HardwareInspector.inspect(application)
            if (inferenceEngine.isBinaryAvailable()) {
                _detectedDevices.value = inferenceEngine.listAvailableDevices()
            }
        }
    }

    fun recordValidation(result: BackendValidationResult) {
        _validationResults.update { it + (result.backend to result) }
    }

    fun refreshHardware(application: Application) {
        appScope.launch(Dispatchers.IO) {
            _hardwareProfile.value = HardwareInspector.inspect(application)
            if (inferenceEngine.isBinaryAvailable()) {
                _detectedDevices.value = inferenceEngine.listAvailableDevices()
            }
        }
    }
}

class LilTorchApp : Application() {
    lateinit var container: LilTorchContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = LilTorchContainer(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(container.lifecycleGuard)
    }

    @Deprecated("Deprecated in Android API 34+, retained for backward compatibility.")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized) {
            container.lifecycleGuard.onTrimMemory(level)
        }
    }
}
