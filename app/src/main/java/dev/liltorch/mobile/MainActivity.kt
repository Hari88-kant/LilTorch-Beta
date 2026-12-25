package dev.liltorch.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import dev.liltorch.mobile.domain.model.AppSettings
import dev.liltorch.mobile.ui.navigation.LilTorchRoot
import dev.liltorch.mobile.ui.theme.LilTorchTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as LilTorchApp).container

        setContent {
            val settings by container.settingsStore.settings.collectAsState(initial = AppSettings())
            LilTorchTheme(
                themeMode = settings.themeMode,
                reducedMotionOverride = settings.reducedMotionOverride
            ) {
                LilTorchRoot(
                    container = container,
                    onboardingCompleted = settings.onboardingCompleted
                )
            }
        }
    }
}
