package com.friday.assistant.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
 * Features:
 * - Liquid color morphing across all 5 theme presets
 * - Spring-animated sizing between Hero centerpiece and active conversation mode
 * - Expanding concentric pulse shockwaves when listening, thinking, or speaking
 * - 6 luminous micro-particles orbiting along tilted harmonic paths
 * - Dual counter-rotating telemetry rings + frosted energy sphere + 7 audio-reactive plasma filaments
 */
@Composable
fun FridayVisualizer(
    state: AssistantState,
    amplitude: Float,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 208.dp,
) {
    val haptic = LocalHapticFeedback.current
    val animatedSize by animateDpAsState(
        targetValue = sizeDp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow),
        label = "core_size",
    )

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
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "fast_scan",
    )
    val pulseWave by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulse_wave",
    )

    val smoothAmp by animateFloatAsState(
        targetValue = amplitude.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.66f, stiffness = 340f),
        label = "amp",
    )

    val accent by animateColorAsState(FridayColors.Accent, tween(450), label = "c_accent")
    val accentSecondary by animateColorAsState(FridayColors.AccentSecondary, tween(450), label = "c_sec")
    val accentSoft by animateColorAsState(FridayColors.AccentSoft, tween(450), label = "c_soft")
    val ambientGlow by animateColorAsState(FridayColors.AmbientGlow, tween(450), label = "c_glow")
    val coreSurface by animateColorAsState(FridayColors.HudSurface, tween(450), label = "c_surf")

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
            .size(animatedSize)
            .semantics { contentDescription = stateDesc }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTap()
                },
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
            val auraRadius = dim * (0.49f + smoothAmp * 0.08f + breathe * 0.028f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = if (isActive) 0.40f else 0.24f),
                        ambientGlow.copy(alpha = if (isActive) 0.20f else 0.11f),
                        secondaryColor.copy(alpha = 0.05f),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy),
                    radius = auraRadius,
                ),
                radius = auraRadius,
                center = Offset(cx, cy),
            )

            // 2. Concentric expanding radar/acoustic pulse rings during active states
            if (isActive) {
                for (waveIdx in 0..1) {
                    val progress = (pulseWave + waveIdx * 0.5f) % 1f
                    val ringRadius = dim * (0.31f + progress * 0.19f)
                    val ringAlpha = (1f - progress) * (0.32f + smoothAmp * 0.28f)
                    drawCircle(
                        color = primaryColor.copy(alpha = ringAlpha.coerceIn(0f, 0.55f)),
                        radius = ringRadius,
                        center = Offset(cx, cy),
                        style = Stroke(width = (1.6f - progress * 0.8f).dp.toPx()),
                    )
                }
            }

            // 3. Outer rotating dual telemetry arcs
            val outerR = dim * 0.435f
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
                    colors = listOf(Color.Transparent, primaryColor.copy(alpha = 0.82f), accentSoft.copy(alpha = 0.95f), Color.Transparent),
                    center = Offset(cx, cy),
                ),
                startAngle = if (isActive) fastScanDeg else outerOrbitDeg,
                sweepAngle = if (state == AssistantState.THINKING) 155f else 88f,
                useCenter = false,
                topLeft = outerTopLeft,
                size = outerRect,
                style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round),
            )
            drawArc(
                color = secondaryColor.copy(alpha = if (isActive) 0.70f else 0.38f),
                startAngle = (if (isActive) fastScanDeg else outerOrbitDeg) + 180f,
                sweepAngle = 58f,
                useCenter = false,
                topLeft = outerTopLeft,
                size = outerRect,
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
            )

            // 4. Counter-rotating precision dashed orbital ring + twin luminous nodes
            val midR = dim * 0.372f
            drawCircle(
                color = accentSoft.copy(alpha = if (isActive) 0.36f else 0.19f),
                radius = midR,
                center = Offset(cx, cy),
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dim * 0.025f, dim * 0.044f), innerOrbitDeg),
                ),
            )
            for (k in 0..1) {
                val angleRad = Math.toRadians((innerOrbitDeg + k * 180f).toDouble())
                val nx = cx + (midR * cos(angleRad)).toFloat()
                val ny = cy + (midR * sin(angleRad)).toFloat()
                drawCircle(
                    color = if (k == 0) accentSoft.copy(alpha = 0.92f) else primaryColor.copy(alpha = 0.72f),
                    radius = (dim * 0.015f).coerceIn(1.8.dp.toPx(), 3.2.dp.toPx()),
                    center = Offset(nx, ny),
                )
            }

            // 5. Six floating micro-energy particles orbiting gracefully around the core
            val particleCount = 6
            val baseAngle = if (isActive) fastScanDeg * 0.75f else outerOrbitDeg
            for (i in 0 until particleCount) {
                val aRad = Math.toRadians((baseAngle + i * (360.0 / particleCount)))
                val orbitRx = dim * (0.40f + (i % 3) * 0.032f)
                val orbitRy = dim * (0.38f + ((i + 1) % 3) * 0.030f)
                val wobble = sin(phase + i * 1.1f) * dim * 0.012f
                val px = cx + (orbitRx * cos(aRad)).toFloat() + wobble
                val py = cy + (orbitRy * sin(aRad)).toFloat() - wobble
                val alpha = (0.35f + 0.50f * ((sin(phase * 1.3f + i * 1.4f) + 1f) * 0.5f)) * (if (isActive) 1f else 0.75f)
                val pRadius = (dim * (0.008f + (i % 2) * 0.004f)).coerceIn(1.2.dp.toPx(), 2.6.dp.toPx())
                drawCircle(
                    color = if (i % 2 == 0) accentSoft.copy(alpha = alpha) else primaryColor.copy(alpha = alpha),
                    radius = pRadius,
                    center = Offset(px, py),
                )
            }

            // 6. Inner smoked frosted-glass neural sphere
            val sphereR = dim * 0.312f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        secondaryColor.copy(alpha = if (isActive) 0.36f else 0.20f),
                        coreSurface.copy(alpha = 0.93f),
                        coreSurface.copy(alpha = 0.97f),
                    ),
                    center = Offset(cx, cy - sphereR * 0.24f),
                    radius = sphereR * 1.25f,
                ),
                radius = sphereR,
                center = Offset(cx, cy),
            )
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        accentSoft.copy(alpha = if (isActive) 0.62f else 0.32f),
                        primaryColor.copy(alpha = 0.28f),
                        secondaryColor.copy(alpha = 0.44f),
                    ),
                    start = Offset(cx - sphereR, cy - sphereR),
                    end = Offset(cx + sphereR, cy + sphereR),
                ),
                radius = sphereR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.3.dp.toPx()),
            )

            // 7. Seven luminous ice-violet plasma filaments reacting live to voice/audio
            val barCount = 7
            val barWidth = (dim * 0.030f).coerceIn(3.dp.toPx(), 5.5.dp.toPx())
            val spacing = barWidth * 1.1f
            val totalWidth = barCount * barWidth + (barCount - 1) * spacing
            val startX = cx - totalWidth / 2f
            val minH = barWidth * 1.6f
            val maxH = sphereR * 1.28f
            val weights = floatArrayOf(0.36f, 0.62f, 0.86f, 1.0f, 0.86f, 0.62f, 0.36f)

            for (i in 0 until barCount) {
                val p = phase + i * 0.58f
                val factor = when (state) {
                    AssistantState.IDLE -> {
                        val b = ((sin(p * 0.9f) + 1f) * 0.5f)
                        0.11f + b * 0.22f * weights[i]
                    }
                    AssistantState.THINKING -> {
                        val wave = ((sin(phase * 2.8f - i * 0.72f) + 1f) * 0.5f)
                        0.18f + wave * 0.66f * weights[i]
                    }
                    AssistantState.LISTENING -> {
                        val ripple = ((sin(p * 2.6f) + 1f) * 0.5f)
                        (0.18f + (smoothAmp * 0.76f + ripple * 0.24f) * weights[i]).coerceIn(0.14f, 1f)
                    }
                    AssistantState.SPEAKING -> {
                        val cadence = ((sin(p * 2.2f) + 1f) * 0.5f)
                        (0.20f + (smoothAmp * 0.70f + cadence * 0.28f) * weights[i]).coerceIn(0.16f, 1f)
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
                            primaryColor.copy(alpha = 0.94f),
                            secondaryColor.copy(alpha = 0.86f),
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
