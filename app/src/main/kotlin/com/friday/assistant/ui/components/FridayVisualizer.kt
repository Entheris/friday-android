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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.friday.assistant.core.common.AssistantState
import com.friday.assistant.ui.theme.FridayColors
import kotlin.math.PI
import kotlin.math.sin

/**
 * Minimalist Stark/FRIDAY luminous orbital visualizer in Warm Amber & Champagne Gold.
 * Sculpted 5-filament wave floating inside a delicate ambient halo; tap to speak or interrupt.
 */
@Composable
fun FridayVisualizer(
    state: AssistantState,
    amplitude: Float,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 156.dp,
) {
    val transition = rememberInfiniteTransition(label = "friday_orbital")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )
    val orbitDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbit",
    )

    val smoothAmp by animateFloatAsState(
        targetValue = amplitude.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 300f),
        label = "amp",
    )

    val coreColor = when (state) {
        AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber
        AssistantState.ERROR -> FridayColors.Crimson
        AssistantState.LISTENING -> FridayColors.AccentSoft
        else -> FridayColors.Accent
    }

    val stateDesc = when (state) {
        AssistantState.IDLE -> "Tap to speak to FRIDAY"
        AssistantState.LISTENING -> "Listening, tap to finish"
        AssistantState.THINKING -> "FRIDAY is thinking"
        AssistantState.SPEAKING -> "FRIDAY is speaking, tap to interrupt"
        AssistantState.AWAITING_CONFIRMATION -> "Confirmation required"
        AssistantState.ERROR -> "Tap to try again"
    }

    Box(
        modifier = modifier
            .size(sizeDp)
            .semantics { contentDescription = stateDesc }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val baseRadius = size.minDimension * 0.44f
            val breathe = ((sin(phase) + 1f) * 0.5f)

            // Soft radial warm ambient aura
            val auraRadius = size.minDimension * (0.48f + smoothAmp * 0.14f + breathe * 0.03f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreColor.copy(alpha = if (state == AssistantState.IDLE) 0.16f else 0.30f),
                        coreColor.copy(alpha = 0.04f),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy),
                    radius = auraRadius,
                ),
                radius = auraRadius,
                center = Offset(cx, cy),
            )

            // Whisper-thin outer precision ring
            drawCircle(
                color = coreColor.copy(alpha = if (state == AssistantState.IDLE) 0.16f else 0.28f),
                radius = baseRadius,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx()),
            )

            // Rotating arc segment during active states (Thinking / Listening / Speaking)
            if (state != AssistantState.IDLE) {
                val arcRadius = baseRadius * 0.88f
                val arcRect = Size(arcRadius * 2f, arcRadius * 2f)
                val arcTopLeft = Offset(cx - arcRadius, cy - arcRadius)
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(Color.Transparent, coreColor.copy(alpha = 0.85f), Color.Transparent),
                        center = Offset(cx, cy),
                    ),
                    startAngle = orbitDeg,
                    sweepAngle = if (state == AssistantState.THINKING) 140f else 90f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcRect,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            // 5 ultra-clean vertical champagne-gold filaments
            val barCount = 5
            val barWidth = (size.minDimension * 0.052f).coerceIn(5.dp.toPx(), 8.dp.toPx())
            val spacing = barWidth * 1.15f
            val totalWidth = barCount * barWidth + (barCount - 1) * spacing
            val startX = cx - totalWidth / 2f
            val minH = barWidth * 1.4f
            val maxH = size.minDimension * 0.44f
            val weights = floatArrayOf(0.52f, 0.82f, 1.0f, 0.82f, 0.52f)

            for (i in 0 until barCount) {
                val p = phase + i * 0.65f
                val factor = when (state) {
                    AssistantState.IDLE -> {
                        val b = ((sin(p * 0.8f) + 1f) * 0.5f)
                        0.08f + b * 0.14f * weights[i]
                    }
                    AssistantState.THINKING -> {
                        val wave = ((sin(phase * 2.4f - i * 0.85f) + 1f) * 0.5f)
                        0.15f + wave * 0.56f * weights[i]
                    }
                    AssistantState.LISTENING -> {
                        val ripple = ((sin(p * 2.5f) + 1f) * 0.5f)
                        (0.16f + (smoothAmp * 0.72f + ripple * 0.22f) * weights[i]).coerceIn(0.14f, 1f)
                    }
                    AssistantState.SPEAKING -> {
                        val cadence = ((sin(p * 2.1f) + 1f) * 0.5f)
                        (0.18f + (smoothAmp * 0.65f + cadence * 0.28f) * weights[i]).coerceIn(0.16f, 1f)
                    }
                    AssistantState.AWAITING_CONFIRMATION -> {
                        val pulse = ((sin(phase * 1.5f) + 1f) * 0.5f)
                        0.20f + pulse * 0.35f * weights[i]
                    }
                    AssistantState.ERROR -> {
                        if (i == 2) 0.32f else 0.10f
                    }
                }

                val h = minH + (maxH - minH) * factor
                val x = startX + i * (barWidth + spacing)
                val topY = cy - h / 2f
                val radius = CornerRadius(barWidth / 2f, barWidth / 2f)

                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            FridayColors.AccentSoft.copy(alpha = 0.96f),
                            coreColor.copy(alpha = 0.88f),
                        ),
                        startY = topY,
                        endY = topY + h,
                    ),
                    topLeft = Offset(x, topY),
                    size = Size(barWidth, h),
                    cornerRadius = radius,
                )
            }
        }
    }
}
