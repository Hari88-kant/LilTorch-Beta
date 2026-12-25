package dev.liltorch.mobile

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.liltorch.mobile.data.security.KeystoreSecretBox
import dev.liltorch.mobile.monitor.HardwareInspector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LilTorchDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun hardwareInspectorReportsValidDeviceState() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val hw = HardwareInspector.inspect(ctx)
        assertTrue(hw.cpuCores >= 1)
        assertTrue(hw.totalRamBytes > 0L)
        assertTrue(hw.totalStorageBytes > 0L)
    }

    @Test
    fun keystoreEncryptDecryptRoundTrip() {
        val secret = "liltorch-local-session-verification"
        val enc = KeystoreSecretBox.encrypt(secret)
        val dec = KeystoreSecretBox.decrypt(enc)
        assertEquals(secret, dec)
    }

    @Test
    fun launchShowsLilTorchUi() {
        // Fresh install shows Onboarding ("Welcome to LilTorch"), returning shows Chat ("LilTorch Chat")
        val hasOnboarding = runCatching {
            composeRule.onNodeWithText("Welcome to LilTorch").assertExists()
            true
        }.getOrDefault(false)
        if (!hasOnboarding) {
            composeRule.onNodeWithText("LilTorch Chat").assertExists()
        }
    }
}
