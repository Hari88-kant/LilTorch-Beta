package dev.liltorch.mobile.service

import android.content.ComponentCallbacks2
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Enforces privacy- and battery-conscious lifecycle behavior:
 * - Cancels active background inference when app leaves foreground (if enabled in settings).
 * - Automatically unloads idle model weights after the configured idle timeout.
 * - Releases model resources under severe Android memory pressure.
 */
class LifecycleGuard(
    private val scope: CoroutineScope,
    private val shouldStopOnBackground: suspend () -> Boolean,
    private val getIdleUnloadMinutes: suspend () -> Int,
    private val onCancelActiveGeneration: () -> Unit,
    private val onUnloadModel: suspend () -> Unit
) : DefaultLifecycleObserver {

    private var idleUnloadJob: Job? = null

    override fun onStart(owner: LifecycleOwner) {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
    }

    override fun onStop(owner: LifecycleOwner) {
        scope.launch {
            if (shouldStopOnBackground()) {
                onCancelActiveGeneration()
            }
            val minutes = getIdleUnloadMinutes()
            if (minutes > 0) {
                idleUnloadJob?.cancel()
                idleUnloadJob = scope.launch {
                    delay(minutes * 60_000L)
                    onUnloadModel()
                }
            }
        }
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            onCancelActiveGeneration()
            scope.launch { onUnloadModel() }
        }
    }
}
