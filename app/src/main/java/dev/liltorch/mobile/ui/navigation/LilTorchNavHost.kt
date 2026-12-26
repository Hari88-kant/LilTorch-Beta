package dev.liltorch.mobile.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import dev.liltorch.mobile.LilTorchContainer
import dev.liltorch.mobile.ui.screens.chat.ChatScreen
import dev.liltorch.mobile.ui.screens.chat.ChatViewModel
import dev.liltorch.mobile.ui.screens.dashboard.DashboardScreen
import dev.liltorch.mobile.ui.screens.diagnostics.DiagnosticsScreen
import dev.liltorch.mobile.ui.screens.models.ModelLibraryScreen
import dev.liltorch.mobile.ui.screens.onboarding.OnboardingScreen
import dev.liltorch.mobile.ui.screens.settings.SettingsScreen
import dev.liltorch.mobile.ui.theme.LocalReducedMotion

enum class LilTorchDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    CHAT("chat", "Chat", Icons.Outlined.ChatBubbleOutline),
    MODELS("models", "Models", Icons.Outlined.Storage),
    DASHBOARD("dashboard", "Metrics", Icons.Outlined.Speed),
    DIAGNOSTICS("diagnostics", "Hardware", Icons.Outlined.Memory),
    SETTINGS("settings", "Settings", Icons.Outlined.Settings)
}

@Composable
fun LilTorchRoot(
    container: LilTorchContainer,
    onboardingCompleted: Boolean
) {
    if (!onboardingCompleted) {
        OnboardingScreen(
            container = container,
            onFinish = {}
        )
        return
    }

    var current by rememberSaveable { mutableStateOf(LilTorchDestination.CHAT) }
    val chatViewModel = remember(container) { ChatViewModel(container) }
    val reducedMotion = LocalReducedMotion.current

    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val navBottomPx = WindowInsets.navigationBars.getBottom(density)
    val isImeVisible = imeBottomPx > navBottomPx

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = if (isImeVisible) {
            WindowInsets.statusBars
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        bottomBar = {
            if (!isImeVisible) {
                androidx.compose.foundation.layout.Column {
                    androidx.compose.material3.HorizontalDivider(
                        color = dev.liltorch.mobile.ui.theme.LocalSurfaceExtras.current.hairlineBorder
                    )
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = androidx.compose.ui.unit.Dp(0f)
                    ) {
                        LilTorchDestination.entries.forEach { dest ->
                            NavigationBarItem(
                                selected = dest == current,
                                onClick = { current = dest },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label, maxLines = 1) },
                                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                    selectedIconColor = dev.liltorch.mobile.ui.theme.LilTorchColors.PeriwinkleGlow,
                                    selectedTextColor = dev.liltorch.mobile.ui.theme.LilTorchColors.PeriwinkleGlow,
                                    indicatorColor = dev.liltorch.mobile.ui.theme.LilTorchColors.Indigo.copy(alpha = 0.28f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            AnimatedContent(
                targetState = current,
                transitionSpec = {
                    if (reducedMotion) fadeIn(initialAlpha = 1f) togetherWith fadeOut(targetAlpha = 1f)
                    else fadeIn() togetherWith fadeOut()
                },
                label = "tab_content"
            ) { dest ->
                when (dest) {
                    LilTorchDestination.CHAT -> ChatScreen(
                        viewModel = chatViewModel,
                        onNavigateToModels = { current = LilTorchDestination.MODELS }
                    )
                    LilTorchDestination.MODELS -> ModelLibraryScreen(container)
                    LilTorchDestination.DASHBOARD -> DashboardScreen(container)
                    LilTorchDestination.DIAGNOSTICS -> DiagnosticsScreen(container)
                    LilTorchDestination.SETTINGS -> SettingsScreen(container)
                }
            }
        }
    }
}
