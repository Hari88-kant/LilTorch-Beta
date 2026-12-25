package dev.liltorch.mobile.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Exposes whether reduced motion is active (either via Android system animator scale == 0
 * or explicit user preference in Settings).
 */
val LocalReducedMotion = compositionLocalOf { false }

fun isSystemReducedMotion(context: Context): Boolean = runCatching {
    val scale = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1.0f
    )
    scale == 0f
}.getOrDefault(false)

@Composable
fun ProvideMotionSettings(
    userReducedMotionOverride: Boolean,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val reduced = remember(userReducedMotionOverride) {
        userReducedMotionOverride || isSystemReducedMotion(context)
    }
    CompositionLocalProvider(LocalReducedMotion provides reduced, content = content)
}
