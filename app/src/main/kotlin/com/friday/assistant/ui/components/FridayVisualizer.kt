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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.friday.assistant.core.common.AssistantState
import com.friday.assistant.ui.theme.FridayColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Living Holographic Neural Core visualizer.
 * Layered luminous nebula aura, counter-rotating holographic telemetry rings, frosted energy core sphere,
 * and 7 live audio-reactive plasma filaments that dance to FRIDAY's voice and your microphone.
 */
@Composable
fun FridayVisualizer(
    state: AssistantState,
    amplitude: Float,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 196.dp,
) {
    val transition = rememberInfiniteTransition(label = "friday_neural_core")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )
    val outerOrbitDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "outer_orbit",
    )
    val innerOrbitDeg by transition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "inner_orbit",
    )
    val fastScanDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "fast_scan",
    )

    val smoothAmp by animateFloatAsState(
        targetValue = amplitude.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 320f),
        label = "amp",
    )

    val accent = FridayColors.Accent
    val accentSecondary = FridayColors.AccentSecondary
    val accentSoft = FridayColors.AccentSoft
    val ambientGlow = FridayColors.AmbientGlow
    val coreSurface = FridayColors.HudSurface

    val primaryColor = when (state) {
        AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber
        AssistantState.ERROR -> FridayColors.Crimson
        AssistantState.LISTENING -> accentSoft
        else -> accent
    }
    val secondaryColor = when (state) {
        AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber.copy(alpha = 0.7f)
        AssistantState.ERROR -> FridayColors.Crimson.copy(alpha = 0.7f)
        else -> accentSecondary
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
            val dim = size.minDimension
            val breathe = ((sin(phase) + 1f) * 0.5f)
            val isActive = state != AssistantState.IDLE

            // 1. Deep multi-stop holographic nebula aura
            val auraRadius = dim * (0.49f + smoothAmp * 0.08f + breathe * 0.025f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = if (isActive) 0.36f else 0.22f),
                        ambientGlow.copy(alpha = if (isActive) 0.18f else 0.10f),
                        secondaryColor.copy(alpha = 0.04f),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy),
                    radius = auraRadius,
                ),
                radius = auraRadius,
                center = Offset(cx, cy),
            )

            // 2. Outer rotating dual telemetry arcs
            val outerR = dim * 0.44f
            val outerRect = Size(outerR * 2f, outerR * 2f)
            val outerTopLeft = Offset(cx - outerR, cy - outerR)
            drawCircle(
                color = primaryColor.copy(alpha = 0.14f),
                radius = outerR,
                center = Offset(cx, cy),
                style = Stroke(width = 0.9.dp.toPx()),
            )
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(Color.Transparent, primaryColor.copy(alpha = 0.78f), accentSoft.copy(alpha = 0.92f), Color.Transparent),
                    center = Offset(cx, cy),
                ),
                startAngle = if (isActive) fastScanDeg else outerOrbitDeg,
                sweepAngle = if (state == AssistantState.THINKING) 145f else 84f,
                useCenter = false,
                topLeft = outerTopLeft,
                size = outerRect,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
            drawArc(
                color = secondaryColor.copy(alpha = if (isActive) 0.65f else 0.35f),
                startAngle = (if (isActive) fastScanDeg else outerOrbitDeg) + 180f,
                sweepAngle = 56f,
                useCenter = false,
                topLeft = outerTopLeft,
                size = outerRect,
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
            )

            // 3. Counter-rotating precision dashed orbital ring + glowing orbital nodes
            val midR = dim * 0.375f
            drawCircle(
                color = accentSoft.copy(alpha = if (isActive) 0.34f else 0.18f),
                radius = midR,
                center = Offset(cx, cy),
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dim * 0.025f, dim * 0.045f), innerOrbitDeg),
                ),
            )
            val nodeAngleRad = Math.toRadians(innerOrbitDeg.toDouble())
            val nodeX = cx + (midR * cos(nodeAngleRad)).toFloat()
            val nodeY = cy + (midR * sin(nodeAngleRad)).toFloat()
            drawCircle(
                color = accentSoft.copy(alpha = 0.9f),
                radius = (dim * 0.016f).coerceIn(2.dp.toPx(), 3.2.dp.toPx()),
                center = Offset(nodeX, nodeY),
            )

            // 4. Inner smoked frosted-glass neural sphere
            val sphereR = dim * 0.315f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        secondaryColor.copy(alpha = if (isActive) 0.32f else 0.18f),
                        coreSurface.copy(alpha = 0.92f),
                        coreSurface.copy(alpha = 0.96f),
                    ),
                    center = Offset(cx, cy - sphereR * 0.25f),
                    radius = sphereR * 1.25f,
                ),
                radius = sphereR,
                center = Offset(cx, cy),
            )
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        accentSoft.copy(alpha = if (isActive) 0.55f else 0.28f),
                        primaryColor.copy(alpha = 0.25f),
                        secondaryColor.copy(alpha = 0.40f),
                    ),
                    start = Offset(cx - sphereR, cy - sphereR),
                    end = Offset(cx + sphereR, cy + sphereR),
                ),
                radius = sphereR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.25.dp.toPx()),
            )

            // 5. Seven luminous ice-violet plasma filaments reacting live to voice/audio
            val barCount = 7
            val barWidth = (dim * 0.030f).coerceIn(3.dp.toPx(), 5.5.dp.toPx())
            val spacing = barWidth * 1.1f
            val totalWidth = barCount * barWidth + (barCount - 1) * spacing
            val startX = cx - totalWidth / 2f
            val minH = barWidth * 1.6f
            val maxH = sphereR * 1.25f
            val weights = floatArrayOf(0.36f, 0.62f, 0.86f, 1.0f, 0.86f, 0.62f, 0.36f)

            for (i in 0 until barCount) {
                val p = phase + i * 0.58f
                val factor = when (state) {
                    AssistantState.IDLE -> {
                        val b = ((sin(p * 0.9f) + 1f) * 0.5f)
                        0.10f + b * 0.20f * weights[i]
                    }
                    AssistantState.THINKING -> {
                        val wave = ((sin(phase * 2.7f - i * 0.72f) + 1f) * 0.5f)
                        0.16f + wave * 0.64f * weights[i]
                    }
                    AssistantState.LISTENING -> {
                        val ripple = ((sin(p * 2.6f) + 1f) * 0.5f)
                        (0.18f + (smoothAmp * 0.74f + ripple * 0.24f) * weights[i]).coerceIn(0.14f, 1f)
                    }
                    AssistantState.SPEAKING -> {
                        val cadence = ((sin(p * 2.2f) + 1f) * 0.5f)
                        (0.20f + (smoothAmp * 0.68f + cadence * 0.28f) * weights[i]).coerceIn(0.16f, 1f)
                    }
                    AssistantState.AWAITING_CONFIRMATION -> {
                        val pulse = ((sin(phase * 1.6f) + 1f) * 0.5f)
                        0.22f + pulse * 0.38f * weights[i]
                    }
                    AssistantState.ERROR -> {
                        if (i == 3) 0.38f else 0.10f
                    }
                }

                val h = minH + (maxH - minH) * factor
                val x = startX + i * (barWidth + spacing)
                val topY = cy - h / 2f
                val radius = CornerRadius(barWidth / 2f, barWidth / 2f)

                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            accentSoft.copy(alpha = 0.98f),
                            primaryColor.copy(alpha = 0.92f),
                            secondaryColor.copy(alpha = 0.85f),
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
