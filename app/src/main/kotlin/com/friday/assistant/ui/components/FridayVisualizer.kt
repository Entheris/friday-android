package com.friday.assistant.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.friday.assistant.core.common.AssistantState
import com.friday.assistant.ui.theme.FridayColors
import kotlin.math.PI
import kotlin.math.sin

/**
 * Signature FRIDAY glowing 5-bar pill audio visualizer inspired by the reference HUD.
 * Tapping starts voice listening or interrupts active TTS (barge-in).
 */
@Composable
fun FridayVisualizer(
    state: AssistantState,
    amplitude: Float,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "friday_vis")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )

    val smoothAmp by animateFloatAsState(
        targetValue = amplitude.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 360f),
        label = "amp",
    )

    val primaryColor = when (state) {
        AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber
        AssistantState.ERROR -> FridayColors.Crimson
        AssistantState.LISTENING -> FridayColors.CyanSoft
        else -> FridayColors.CyanGlow
    }

    val stateDesc = when (state) {
        AssistantState.IDLE -> "Tap to speak to FRIDAY"
        AssistantState.LISTENING -> "Listening, tap to stop"
        AssistantState.THINKING -> "FRIDAY is processing"
        AssistantState.SPEAKING -> "FRIDAY is speaking, tap to interrupt"
        AssistantState.AWAITING_CONFIRMATION -> "Awaiting confirmation"
        AssistantState.ERROR -> "Error state, tap to retry"
    }

    Box(
        modifier = modifier
            .width(220.dp)
            .height(104.dp)
            .semantics { contentDescription = stateDesc }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val centerX = size.width / 2f
            val centerY = size.height / 2f

            // Subtle ambient radial HUD glow
            val glowRadius = size.minDimension * (0.62f + smoothAmp * 0.25f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = if (state == AssistantState.IDLE) 0.14f else 0.28f),
                        Color.Transparent,
                    ),
                    center = Offset(centerX, centerY),
                    radius = glowRadius,
                ),
                radius = glowRadius,
                center = Offset(centerX, centerY),
            )

            // Crisp outer HUD reticle ring when active
            if (state != AssistantState.IDLE) {
                drawCircle(
                    color = primaryColor.copy(alpha = 0.22f),
                    radius = size.minDimension * 0.48f,
                    center = Offset(centerX, centerY),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
            }

            // 5 glowing vertical pill bars (classic FRIDAY silhouette)
            val barCount = 5
            val barWidth = 14.dp.toPx()
            val spacing = 11.dp.toPx()
            val totalWidth = barCount * barWidth + (barCount - 1) * spacing
            val startX = centerX - totalWidth / 2f
            val minBarH = 14.dp.toPx()
            val maxBarH = 74.dp.toPx()

            val shapeWeights = floatArrayOf(0.58f, 0.85f, 1.0f, 0.85f, 0.58f)

            for (i in 0 until barCount) {
                val barPhase = phase + i * 0.72f
                val factor = when (state) {
                    AssistantState.IDLE -> {
                        val breathe = ((sin(barPhase * 0.7f) + 1f) * 0.5f)
                        0.05f + breathe * 0.08f * shapeWeights[i]
                    }
                    AssistantState.THINKING -> {
                        val wave = ((sin(phase * 2.2f - i * 0.85f) + 1f) * 0.5f)
                        0.16f + wave * 0.58f * shapeWeights[i]
                    }
                    AssistantState.LISTENING -> {
                        val ripple = ((sin(barPhase * 2.6f) + 1f) * 0.5f)
                        (0.18f + (smoothAmp * 0.72f + ripple * 0.24f) * shapeWeights[i]).coerceIn(0.14f, 1f)
                    }
                    AssistantState.SPEAKING -> {
                        val cadence = ((sin(barPhase * 2.0f) + 1f) * 0.5f)
                        (0.20f + (smoothAmp * 0.65f + cadence * 0.30f) * shapeWeights[i]).coerceIn(0.16f, 1f)
                    }
                    AssistantState.AWAITING_CONFIRMATION -> {
                        val pulse = ((sin(phase * 1.4f) + 1f) * 0.5f)
                        0.22f + pulse * 0.35f * shapeWeights[i]
                    }
                    AssistantState.ERROR -> {
                        0.15f + if (i == 2) 0.25f else 0.05f
                    }
                }

                val h = minBarH + (maxBarH - minBarH) * factor
                val x = startX + i * (barWidth + spacing)
                val topY = centerY - h / 2f
                val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

                // Soft outer bar halo
                drawRoundRect(
                    color = primaryColor.copy(alpha = 0.22f),
                    topLeft = Offset(x - 2.dp.toPx(), topY - 2.dp.toPx()),
                    size = Size(barWidth + 4.dp.toPx(), h + 4.dp.toPx()),
                    cornerRadius = CornerRadius((barWidth + 4.dp.toPx()) / 2f),
                )

                // Core luminous pill
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = 0.95f),
                            primaryColor.copy(alpha = 0.78f),
                        ),
                        startY = topY,
                        endY = topY + h,
                    ),
                    topLeft = Offset(x, topY),
                    size = Size(barWidth, h),
                    cornerRadius = corner,
                )
            }
        }
    }
}
