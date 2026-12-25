package dev.liltorch.mobile.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.liltorch.mobile.domain.model.BenchmarkRun
import dev.liltorch.mobile.ui.theme.LilTorchColors
import dev.liltorch.mobile.ui.theme.LocalReducedMotion

/**
 * Horizontal comparison bar chart visually distinguishing Termux reference baselines
 * from actual measured APK runs. Never mixes them without an explicit label.
 */
@Composable
fun BenchmarkComparisonChart(
    runs: List<BenchmarkRun>,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotion.current
    val maxTps = (runs.maxOfOrNull { it.tokensPerSecond } ?: 1.0).coerceAtLeast(1.0)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        runs.forEach { run ->
            val fraction = (run.tokensPerSecond / maxTps).toFloat().coerceIn(0.02f, 1f)
            val animFraction by animateFloatAsState(
                targetValue = fraction,
                animationSpec = tween(if (reducedMotion) 0 else 420),
                label = "bar_${run.id}"
            )
            val barColors = if (run.isReferenceTermux) {
                listOf(LilTorchColors.Indigo.copy(alpha = 0.65f), LilTorchColors.Periwinkle.copy(alpha = 0.55f))
            } else {
                listOf(LilTorchColors.Emerald, LilTorchColors.Sky)
            }
            val label = buildString {
                append(run.backend.shortLabel)
                if (run.hexagonPowerMode != "n/a") {
                    append(" • ")
                    append(run.hexagonPowerMode)
                } else {
                    append(" • ")
                    append("${run.cpuThreads}T")
                }
                append(if (run.isReferenceTermux) " [Ref]" else " [APK]")
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "%.2f tok/s".format(run.tokensPerSecond),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (run.isReferenceTermux) LilTorchColors.Periwinkle else LilTorchColors.Emerald
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val barWidth = size.width * animFraction
                        drawRoundRect(
                            brush = Brush.horizontalGradient(barColors),
                            topLeft = Offset.Zero,
                            size = Size(barWidth, size.height),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LegendDot(color = LilTorchColors.Indigo.copy(alpha = 0.7f), label = "Termux Reference")
            LegendDot(color = LilTorchColors.Emerald, label = "Measured APK")
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .width(10.dp)
                .height(10.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
