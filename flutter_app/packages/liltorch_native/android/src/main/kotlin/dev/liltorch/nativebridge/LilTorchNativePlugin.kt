package dev.liltorch.nativebridge

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.PluginRegistry
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class LilTorchNativePlugin :
    FlutterPlugin,
    MethodChannel.MethodCallHandler,
    ActivityAware,
    PluginRegistry.ActivityResultListener,
    ComponentCallbacks2 {

    companion object {
        private const val REQ_PICK_FILES = 48101
        private const val REQ_PICK_IMAGES = 48102
        private const val MAX_IMPORT_BYTES = 8L * 1024L * 1024L * 1024L // 8 GiB hard safety ceiling
        private val worker = Executors.newSingleThreadExecutor()

        init {
            System.loadLibrary("liltorch_native")
        }

        internal fun sanitizeFilename(raw: String?): String {
            val base = (raw ?: "imported.bin")
                .replace('\u0000', '_')
                .replace('\\', '/')
                .substringAfterLast('/')
                .replace("..", "_")
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('.', '_', ' ')
            return if (base.isEmpty()) "imported.bin" else base.take(120)
        }
    }

    private lateinit var channel: MethodChannel
    private lateinit var appContext: Context
    private var activityBinding: ActivityPluginBinding? = null
    private var pendingPickResult: MethodChannel.Result? = null
    private var pendingPickAllowedExt: Set<String> = emptySet()
    private var pendingPickMaxBytes: Long = MAX_IMPORT_BYTES
    private var pendingPickSubdir: String = "liltorch_imports"
    private val main = Handler(Looper.getMainLooper())

    private external fun loadNative(path: ByteArray, gpuLayers: Int, useMmap: Int): Int
    private external fun configureNative(ctxLen: Int, threads: Int, temperature: Float, topP: Float): Int
    private external fun beginNative(roles: Array<ByteArray>, texts: Array<ByteArray>, max: Int): Int
    private external fun nextNative(): ByteArray?
    private external fun statsNative(): LongArray
    private external fun errorNative(): String
    private external fun cancelNative()
    private external fun resetNative()
    private external fun trimMemoryNative()
    private external fun unloadNative()

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        appContext = binding.applicationContext
        appContext.registerComponentCallbacks(this)
        channel = MethodChannel(binding.binaryMessenger, "dev.liltorch/runtime.v1")
        channel.setMethodCallHandler(this)
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        appContext.unregisterComponentCallbacks(this)
        cancelNative()
        worker.execute { unloadNative() }
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activityBinding = binding
        binding.addActivityResultListener(this)
    }

    override fun onDetachedFromActivityForConfigChanges() {
        activityBinding?.removeActivityResultListener(this)
        activityBinding = null
    }

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
        activityBinding = binding
        binding.addActivityResultListener(this)
    }

    override fun onDetachedFromActivity() {
        activityBinding?.removeActivityResultListener(this)
        activityBinding = null
        pendingPickResult?.error("cancelled", "Activity detached while picker was open.", null)
        pendingPickResult = null
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            cancelNative()
            worker.execute { trimMemoryNative() }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    override fun onLowMemory() {
        cancelNative()
        worker.execute { trimMemoryNative() }
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        // Immediate atomic cancel bypasses the serial worker queue so prefill stops promptly.
        if (call.method == "cancel") {
            cancelNative()
            result.success(null)
            return
        }
        if (call.method == "pickFiles") {
            launchFilePicker(call, result, imagesOnly = false)
            return
        }
        if (call.method == "pickImages") {
            launchFilePicker(call, result, imagesOnly = true)
            return
        }

        worker.execute {
            try {
                val value: Any? = when (call.method) {
                    "load" -> {
                        val path = requireNotNull(call.argument<String>("path"))
                        val useMmap = if (call.argument<Boolean>("useMmap") != false) 1 else 0
                        // This Flutter preview bridge compiles the portable ARM64 CPU backend only.
                        // Never report Qualcomm Hexagon/OpenCL or MediaTek NPU as active from this bridge.
                        val safeGpuLayers = 0
                        check(loadNative(path.toByteArray(Charsets.UTF_8), safeGpuLayers, useMmap) == 0) {
                            errorNative()
                        }
                        "CPU (ARM64)"
                    }
                    "configure" -> {
                        val ctxLen = call.argument<Int>("contextLength") ?: 1024
                        val threads = call.argument<Int>("threads") ?: 2
                        val temperature = (call.argument<Double>("temperature") ?: 0.2).toFloat()
                        val topP = (call.argument<Double>("topP") ?: 0.9).toFloat()
                        check(configureNative(ctxLen, threads, temperature, topP) == 0) { errorNative() }
                        null
                    }
                    "begin" -> {
                        val messages = requireNotNull(call.argument<List<Map<String, String>>>("messages"))
                        val roles = messages.map { requireNotNull(it["role"]).toByteArray(Charsets.UTF_8) }.toTypedArray()
                        val texts = messages.map { requireNotNull(it["content"]).toByteArray(Charsets.UTF_8) }.toTypedArray()
                        check(beginNative(roles, texts, requireNotNull(call.argument<Int>("maxTokens"))) == 0) {
                            errorNative()
                        }
                        null
                    }
                    "next" -> nextNative()
                    "getStats" -> statsToMap(statsNative())
                    "getCapabilities" -> probeCapabilities()
                    "getTelemetry" -> readTelemetry()
                    "getDirectories" -> mapOf(
                        "documents" to appContext.filesDir.absolutePath,
                        "cache" to appContext.cacheDir.absolutePath,
                        "support" to appContext.noBackupFilesDir.absolutePath
                    )
                    "extractPdfText" -> {
                        val path = requireNotNull(call.argument<String>("path"))
                        extractPdfText(path)
                    }
                    "recognizeImageText" -> mapOf(
                        "available" to false,
                        "isOcrBased" to true,
                        "text" to "",
                        "blocks" to 0,
                        "note" to "On-device OCR in the Flutter Android preview is pending ML Kit binding; use the production Kotlin app (v0.3.1-alpha) for bundled ML Kit OCR."
                    )
                    "sha256File" -> {
                        val path = requireNotNull(call.argument<String>("path"))
                        computeSha256(path)
                    }
                    "reset" -> {
                        resetNative()
                        null
                    }
                    "trimMemory" -> {
                        trimMemoryNative()
                        null
                    }
                    "unload" -> {
                        unloadNative()
                        null
                    }
                    else -> {
                        main.post { result.notImplemented() }
                        return@execute
                    }
                }
                main.post { result.success(value) }
            } catch (e: Exception) {
                main.post { result.error("native_runtime", e.message, null) }
            }
        }
    }

    private fun launchFilePicker(call: MethodCall, result: MethodChannel.Result, imagesOnly: Boolean) {
        val activity = activityBinding?.activity
        if (activity == null) {
            result.error("no_activity", "No active Android screen to open the file picker.", null)
            return
        }
        if (pendingPickResult != null) {
            result.error("picker_busy", "A file picker dialog is already open.", null)
            return
        }
        val allowMultiple = call.argument<Boolean>("allowMultiple") ?: false
        val extList = call.argument<List<String>>("allowedExtensions").orEmpty()
            .map { it.lowercase(Locale.US).trimStart('.') }
            .toSet()
        val maxMb = call.argument<Int>("maxFileSizeMb") ?: 4096
        pendingPickResult = result
        pendingPickAllowedExt = extList
        pendingPickMaxBytes = maxMb.toLong().coerceAtLeast(1L) * 1024L * 1024L
        pendingPickSubdir = if (imagesOnly) "liltorch_attachments" else "liltorch_imports"

        val intent = if (imagesOnly && Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = "image/*"
                if (allowMultiple) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 10)
            }
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = if (imagesOnly) "image/*" else "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            activity.startActivityForResult(intent, if (imagesOnly) REQ_PICK_IMAGES else REQ_PICK_FILES)
        } catch (e: Exception) {
            pendingPickResult = null
            result.error("picker_failed", e.message ?: "Unable to launch system picker.", null)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_PICK_FILES && requestCode != REQ_PICK_IMAGES) return false
        val callback = pendingPickResult ?: return false
        pendingPickResult = null

        if (resultCode != Activity.RESULT_OK || data == null) {
            callback.success(emptyList<Map<String, Any>>())
            return true
        }

        val uris = mutableListOf<Uri>()
        data.data?.let { uris.add(it) }
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }
        val allowedExt = pendingPickAllowedExt
        val maxBytes = pendingPickMaxBytes
        val subdir = pendingPickSubdir

        worker.execute {
            try {
                val outDir = File(appContext.noBackupFilesDir, subdir).apply { mkdirs() }
                val results = mutableListOf<Map<String, Any>>()
                for (uri in uris) {
                    val rawName = queryDisplayName(uri)
                    // Strict sanitization prevents CVE-2026-38093-style path traversal via DISPLAY_NAME.
                    val safeName = sanitizeFilename(rawName)
                    val ext = safeName.substringAfterLast('.', "").lowercase(Locale.US)
                    if (allowedExt.isNotEmpty() && ext !in allowedExt) {
                        continue
                    }
                    val target = File(outDir, "${UUID.randomUUID().toString().take(8)}_$safeName")
                    val canonicalDir = outDir.canonicalPath + File.separator
                    if (!target.canonicalPath.startsWith(canonicalDir)) {
                        throw SecurityException("Rejected unsafe filename from content provider.")
                    }
                    var copied = 0L
                    try {
                        appContext.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(target).use { output ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    copied += n
                                    if (copied > maxBytes) {
                                        throw IllegalStateException("File exceeds maximum allowed size (${maxBytes / (1024 * 1024)} MB).")
                                    }
                                    output.write(buf, 0, n)
                                }
                            }
                        } ?: throw IllegalStateException("ContentResolver could not open selected file.")
                    } catch (e: Exception) {
                        target.delete()
                        throw e
                    }
                    results.add(
                        mapOf(
                            "path" to target.absolutePath,
                            "name" to safeName,
                            "sizeBytes" to copied,
                            "extension" to ext
                        )
                    )
                }
                main.post { callback.success(results) }
            } catch (e: Exception) {
                main.post { callback.error("import_error", e.message ?: "File import failed.", null) }
            }
        }
        return true
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun statsToMap(s: LongArray): Map<String, Any> = mapOf(
        "loadMs" to s[0],
        "prefillMs" to s[1],
        "decodeMs" to s[2],
        "promptTokens" to s[3],
        "generatedTokens" to s[4],
        "contextUsed" to s[5],
        "contextLimit" to s[6],
        "modelLayers" to s[7],
        "modelSizeBytes" to s[8],
        "gpuLayersRequested" to s[9],
        "gpuOffloadSupported" to (s[10] != 0L),
        "kvReusedTokens" to (if (s.size > 11) s[11] else 0L),
        "ctxReused" to (s.size > 12 && s[12] != 0L)
    )

    private fun probeCapabilities(): Map<String, Any> {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val stat = StatFs(appContext.filesDir.absolutePath)
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE
        val socLower = "${Build.HARDWARE} ${soc} ${Build.BOARD}".lowercase(Locale.US)
        val isQualcomm = socLower.contains("qcom") || socLower.contains("snapdragon") || socLower.contains("sm")
        val isMediaTek = socLower.contains("mt") || socLower.contains("dimensity") || socLower.contains("mediatek")
        val openCl = File("/system/vendor/lib64/libOpenCL.so").exists() || File("/vendor/lib64/libOpenCL.so").exists()
        val fastRpc = File("/vendor/lib64/libcdsprpc.so").exists() || File("/system/lib64/libcdsprpc.so").exists()
        val cpuFlags = try {
            File("/proc/cpuinfo").useLines { lines ->
                lines.firstOrNull { it.startsWith("Features") }?.substringAfter(':')?.trim() ?: "unknown"
            }
        } catch (_: Exception) {
            "unavailable"
        }
        return mapOf(
            "platform" to "android",
            "manufacturer" to Build.MANUFACTURER,
            "model" to Build.MODEL,
            "socModel" to soc,
            "hardware" to Build.HARDWARE,
            "osVersion" to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "cpuCores" to Runtime.getRuntime().availableProcessors(),
            "abis" to Build.SUPPORTED_ABIS.toList(),
            "cpuFlags" to cpuFlags.take(180),
            "totalRamBytes" to mi.totalMem,
            "availableRamBytes" to mi.availMem,
            "freeStorageBytes" to stat.availableBytes,
            "isQualcomm" to isQualcomm,
            "isMediaTek" to isMediaTek,
            "metalSupported" to false,
            "gpuBackendName" to "Not active in Flutter preview bridge",
            "npuBackendName" to when {
                isQualcomm && fastRpc -> "Qualcomm Hexagon (production Kotlin app only)"
                isMediaTek -> "MediaTek NPU (LiteRT-LM RESEARCH_ONLY; not GGUF)"
                else -> "Unavailable"
            },
            "openClLibPresent" to openCl,
            "hexagonFastRpcPresent" to fastRpc,
            "aneSupported" to false,
            "batteryTempAvailable" to true,
            "ocrAvailable" to false,
            "pdfTextAvailable" to (Build.VERSION.SDK_INT >= 35)
        )
    }

    private fun readTelemetry(): Map<String, Any?> {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermalCode = if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else -1
        val thermalLabel = when (thermalCode) {
            0 -> "Nominal"
            1 -> "Light"
            2 -> "Moderate"
            3 -> "Severe"
            4 -> "Critical"
            5 -> "Emergency"
            6 -> "Shutdown"
            else -> "Unavailable"
        }
        val batIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val batteryTempC = if (tempTenths != Int.MIN_VALUE) tempTenths / 10.0 else null
        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        return mapOf(
            "availableRamBytes" to mi.availMem,
            "totalRamBytes" to mi.totalMem,
            "lowMemory" to mi.lowMemory,
            "thermalCode" to thermalCode,
            "thermalLabel" to thermalLabel,
            "batteryPercent" to batteryPct,
            "batteryTempC" to batteryTempC,
            "batteryTempAvailable" to (batteryTempC != null),
            "isCharging" to isCharging
        )
    }

    private fun extractPdfText(path: String): Map<String, Any> {
        if (Build.VERSION.SDK_INT < 35) {
            return mapOf(
                "supported" to false,
                "pages" to emptyList<Map<String, Any>>(),
                "error" to "Native PdfRenderer text extraction requires Android 15+ (API 35)."
            )
        }
        val file = File(path)
        if (!file.exists()) {
            return mapOf("supported" to true, "pages" to emptyList<Map<String, Any>>(), "error" to "PDF file not found.")
        }
        val pages = mutableListOf<Map<String, Any>>()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val count = renderer.pageCount.coerceAtMost(200)
                for (i in 0 until count) {
                    renderer.openPage(i).use { page ->
                        val text = page.textContents.joinToString("\n") { it.text }.trim()
                        pages.add(
                            mapOf(
                                "page" to (i + 1),
                                "text" to text,
                                "isScanned" to (text.length < 15)
                            )
                        )
                    }
                }
            }
        }
        return mapOf("supported" to true, "pages" to pages, "error" to "")
    }

    private fun computeSha256(path: String): String {
        val file = File(path)
        if (!file.exists()) error("File not found for SHA-256 check.")
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
