package dev.liltorch.mobile.monitor

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.os.Environment
import android.os.StatFs
import dev.liltorch.mobile.domain.model.HardwareProfile
import dev.liltorch.mobile.engine.ServerLaunchConfigBuilder
import java.io.File

/**
 * Inspects real device hardware capabilities without requiring root access.
 */
object HardwareInspector {

    fun inspect(context: Context): HardwareProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val statFs = StatFs(Environment.getDataDirectory().path)
        val totalStorage = statFs.blockCountLong * statFs.blockSizeLong
        val availStorage = statFs.availableBlocksLong * statFs.blockSizeLong

        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it != Build.UNKNOWN }.orEmpty()
        } else {
            ""
        }

        val nativeLibDir = context.applicationInfo.nativeLibraryDir.orEmpty()
        val nativeDir = File(nativeLibDir)
        val packagedServer = File(nativeDir, ServerLaunchConfigBuilder.SERVER_BINARY_NAME).exists()
        val htpLib = nativeDir.listFiles()?.any { it.name.startsWith("libggml-htp-") } == true

        val openClLib = listOf(
            "/vendor/lib64/libOpenCL.so",
            "/system/vendor/lib64/libOpenCL.so",
            "/system/lib64/libOpenCL.so"
        ).any { File(it).exists() }

        val cdsprpcLib = listOf(
            "/vendor/lib64/libcdsprpc.so",
            "/system/vendor/lib64/libcdsprpc.so",
            "/vendor/lib64/libadsprpc.so"
        ).any { File(it).exists() }

        val adsprpcNode = listOf("/dev/adsprpc-smd", "/dev/cdsprpc-smd").any { File(it).exists() }

        val cpuCores = Runtime.getRuntime().availableProcessors()
        val cpuMaxFreqs = readCpuMaxFreqMhz(cpuCores)
        val gpuRenderer = queryGpuRenderer()

        val isPrimary = Build.MODEL.equals("RMX3853", ignoreCase = true) ||
            socModel.contains("SM7675", ignoreCase = true)

        return HardwareProfile(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            device = Build.DEVICE,
            androidVersion = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString(),
            sdkInt = Build.VERSION.SDK_INT,
            socModel = socModel.ifBlank { Build.HARDWARE },
            hardwareBoard = Build.HARDWARE,
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            cpuCores = cpuCores,
            cpuMaxFreqMhz = cpuMaxFreqs,
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            totalStorageBytes = totalStorage,
            availableStorageBytes = availStorage,
            gpuRendererLabel = gpuRenderer,
            openClLibraryPresent = openClLib,
            cdsprpcLibraryPresent = cdsprpcLib,
            adsprpcNodePresent = adsprpcNode,
            packagedServerPresent = packagedServer,
            hexagonHtpLibPresent = htpLib,
            isPrimaryTargetDevice = isPrimary,
            nativeDirPath = nativeLibDir
        )
    }

    private fun readCpuMaxFreqMhz(coreCount: Int): List<Int> {
        return (0 until coreCount).mapNotNull { idx ->
            runCatching {
                val f = File("/sys/devices/system/cpu/cpu$idx/cpufreq/cpuinfo_max_freq")
                if (f.exists() && f.canRead()) {
                    f.readText().trim().toLong() / 1000L
                } else null
            }.getOrNull()?.toInt()
        }
    }

    private fun queryGpuRenderer(): String = runCatching {
        val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return@runCatching "Unknown GPU"
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return@runCatching "Unknown GPU"
        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)
        val config = configs[0] ?: return@runCatching "Unknown GPU"
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val eglContext: EGLContext = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        val eglSurface: EGLSurface = EGL14.eglCreatePbufferSurface(display, config, surfAttribs, 0)
        EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)
        val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "Unknown GPU"
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, eglSurface)
        EGL14.eglDestroyContext(display, eglContext)
        EGL14.eglTerminate(display)
        renderer
    }.getOrDefault("Unavailable")
}
