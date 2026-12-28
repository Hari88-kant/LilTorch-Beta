package dev.liltorch.nativebridge

import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors

class LilTorchNativePlugin : FlutterPlugin, MethodChannel.MethodCallHandler {
    companion object {
        private val worker = Executors.newSingleThreadExecutor()
        init { System.loadLibrary("liltorch_native") }
    }
    private lateinit var channel: MethodChannel
    private val main = Handler(Looper.getMainLooper())
    private external fun loadNative(path: ByteArray): Int
    private external fun beginNative(roles: Array<ByteArray>, texts: Array<ByteArray>, max: Int): Int
    private external fun nextNative(): ByteArray?
    private external fun errorNative(): String
    private external fun resetNative()
    private external fun unloadNative()

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel = MethodChannel(binding.binaryMessenger, "dev.liltorch/runtime.v1")
        channel.setMethodCallHandler(this)
    }
    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        worker.execute { unloadNative() }
    }
    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        worker.execute {
            try {
                val value: Any? = when (call.method) {
                    "load" -> {
                        val path = requireNotNull(call.argument<String>("path"))
                        check(loadNative(path.toByteArray(Charsets.UTF_8)) == 0) { errorNative() }
                        "CPU (ARM64)"
                    }
                    "begin" -> {
                        val messages = requireNotNull(call.argument<List<Map<String,String>>>("messages"))
                        val roles = messages.map { requireNotNull(it["role"]).toByteArray(Charsets.UTF_8) }.toTypedArray()
                        val texts = messages.map { requireNotNull(it["content"]).toByteArray(Charsets.UTF_8) }.toTypedArray()
                        check(beginNative(roles, texts, requireNotNull(call.argument<Int>("maxTokens"))) == 0) { errorNative() }
                        null
                    }
                    "next" -> nextNative()
                    "reset" -> { resetNative(); null }
                    "unload" -> { unloadNative(); null }
                    else -> { main.post { result.notImplemented() }; return@execute }
                }
                main.post { result.success(value) }
            } catch (e: Exception) {
                main.post { result.error("native_runtime", e.message, null) }
            }
        }
    }
}
