package com.friday.assistant.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.friday.assistant.core.common.AssistantState
import com.friday.assistant.ui.theme.FridayColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val FILAMENT_WEIGHTS = floatArrayOf(0.36f, 0.62f, 0.86f, 1.0f, 0.86f, 0.62f, 0.36f)
private const val TWO_PI = (2.0 * PI).toFloat()

/**
 * Battery-optimized Living Holographic Neural Core visualizer.
 *
 * Efficiency architecture (zero visual compromise):
 * - Lifecycle-aware: suspends completely on ON_PAUSE / background / screen-off (0% background GPU drain).
 * - Single unified clock replacing 5 concurrent infinite transitions.
 * - Adaptive frame pacing: ~28 fps during gentle IDLE breathing (allows LTPO OLED displays to save power)
 *   and full native refresh rate during LISTENING / THINKING / SPEAKING.
 * - Pre-hoisted color lists and weight tables to minimize per-frame GC allocations.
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
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val animatedSize by animateDpAsState(
        targetValue = sizeDp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow),
        label = "core_size",
    )

    val isActiveState = state != AssistantState.IDLE && state != AssistantState.ERROR
    var clockSec by remember { mutableFloatStateOf(0f) }

    // Unified adaptive clock: pauses completely when backgrounded; ~28fps in IDLE, full vsync when active
    LaunchedEffect(isResumed, isActiveState) {
        if (!isResumed) return@LaunchedEffect
        var lastNs = 0L
        while (isActive) {
            if (isActiveState) {
                withFrameNanos { frameNs ->
                    if (lastNs != 0L) {
                        val dt = ((frameNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
                        clockSec = (clockSec + dt) % 3600f
                    }
                    lastNs = frameNs
                }
            } else {
                // Gentle ~28fps cadence for subtle idle breathing & slow orbit (major LTPO OLED battery win)
                delay(36L)
                clockSec = (clockSec + 0.036f) % 3600f
                lastNs = 0L
            }
        }
    }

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

    val isListening = state == AssistantState.LISTENING
    val primaryColor by animateColorAsState(
        targetValue = when (state) {
            AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber
            AssistantState.ERROR -> FridayColors.Crimson
            AssistantState.LISTENING -> FridayColors.Emerald
            else -> accent
        },
        animationSpec = tween(220),
        label = "core_primary",
    )
    val secondaryColor by animateColorAsState(
        targetValue = when (state) {
            AssistantState.AWAITING_CONFIRMATION -> FridayColors.Amber.copy(alpha = 0.7f)
            AssistantState.ERROR -> FridayColors.Crimson.copy(alpha = 0.7f)
            AssistantState.LISTENING -> Color(0xFF38BDF8)
            else -> accentSecondary
        },
        animationSpec = tween(220),
        label = "core_secondary",
    )

    // Hoisted color lists so Canvas.onDraw doesn't re-allocate Lists every frame
    val auraColors = remember(primaryColor, ambientGlow, secondaryColor, isActiveState, isListening) {
        listOf(
            primaryColor.copy(alpha = if (isListening) 0.56f else if (isActiveState) 0.40f else 0.24f),
            (if (isListening) secondaryColor else ambientGlow).copy(alpha = if (isListening) 0.28f else if (isActiveState) 0.20f else 0.11f),
            secondaryColor.copy(alpha = 0.06f),
            Color.Transparent,
        )
    }
    val sweepArcColors = remember(primaryColor, accentSoft) {
        listOf(Color.Transparent, primaryColor.copy(alpha = 0.82f), accentSoft.copy(alpha = 0.95f), Color.Transparent)
    }
    val sphereFillColors = remember(secondaryColor, coreSurface, isActiveState) {
        listOf(
            secondaryColor.copy(alpha = if (isActiveState) 0.36f else 0.20f),
            coreSurface.copy(alpha = 0.93f),
            coreSurface.copy(alpha = 0.97f),
        )
    }
    val sphereStrokeColors = remember(accentSoft, primaryColor, secondaryColor, isActiveState) {
        listOf(
            accentSoft.copy(alpha = if (isActiveState) 0.62f else 0.32f),
            primaryColor.copy(alpha = 0.28f),
            secondaryColor.copy(alpha = 0.44f),
        )
    }
    val filamentColors = remember(accentSoft, primaryColor, secondaryColor) {
        listOf(
            accentSoft.copy(alpha = 0.98f),
            primaryColor.copy(alpha = 0.94f),
            secondaryColor.copy(alpha = 0.86f),
        )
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
            val center = Offset(cx, cy)

            val phase = (clockSec / 2.4f) * TWO_PI
            val outerOrbitDeg = (clockSec * 30f) % 360f
            val innerOrbitDeg = 360f - ((clockSec * 50f) % 360f)
            val fastScanDeg = (clockSec * 163.6f) % 360f
            val pulseWave = (clockSec / if (isListening) 1.30f else 2.0f) % 1f

            val breathe = ((sin(phase) + 1f) * 0.5f)
            val isActive = state != AssistantState.IDLE

            // 1. Deep multi-stop holographic nebula aura
            val auraRadius = dim * (0.49f + smoothAmp * 0.09f + breathe * 0.028f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = auraColors,
                    center = center,
                    radius = auraRadius,
                ),
                radius = auraRadius,
                center = center,
            )

            // 2. Concentric expanding radar/acoustic pulse rings during active states (3 vivid sonar waves while LISTENING!)
            if (isActive) {
                val waveCount = if (isListening) 3 else 2
                for (waveIdx in 0 until waveCount) {
                    val progress = (pulseWave + waveIdx.toFloat() / waveCount) % 1f
                    val ringRadius = dim * (0.29f + progress * 0.22f)
                    val baseAlpha = if (isListening) (0.58f + smoothAmp * 0.34f) else (0.32f + smoothAmp * 0.28f)
                    val ringAlpha = (1f - progress) * baseAlpha
                    drawCircle(
                        color = primaryColor.copy(alpha = ringAlpha.coerceIn(0f, 0.78f)),
                        radius = ringRadius,
                        center = center,
                        style = Stroke(width = ((if (isListening) 2.5f else 1.6f) - progress * 1.1f).dp.toPx()),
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
                center = center,
                style = Stroke(width = 0.9.dp.toPx()),
            )
            val arcStart = if (isActive) fastScanDeg else outerOrbitDeg
            drawArc(
                brush = Brush.sweepGradient(
                    colors = sweepArcColors,
                    center = center,
                ),
                startAngle = arcStart,
                sweepAngle = if (state == AssistantState.THINKING) 155f else 88f,
                useCenter = false,
                topLeft = outerTopLeft,
                size = outerRect,
                style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round),
            )
            drawArc(
                color = secondaryColor.copy(alpha = if (isActive) 0.70f else 0.38f),
                startAngle = arcStart + 180f,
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
                center = center,
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dim * 0.025f, dim * 0.044f), innerOrbitDeg),
                ),
            )
            val nodeR = (dim * 0.015f).coerceIn(1.8.dp.toPx(), 3.2.dp.toPx())
            for (k in 0..1) {
                val angleRad = Math.toRadians((innerOrbitDeg + k * 180f).toDouble())
                val nx = cx + (midR * cos(angleRad)).toFloat()
                val ny = cy + (midR * sin(angleRad)).toFloat()
                drawCircle(
                    color = if (k == 0) accentSoft.copy(alpha = 0.92f) else primaryColor.copy(alpha = 0.72f),
                    radius = nodeR,
                    center = Offset(nx, ny),
                )
            }

            // 5. Six floating micro-energy particles orbiting gracefully around the core
            val baseAngle = if (isActive) fastScanDeg * 0.75f else outerOrbitDeg
            for (i in 0 until 6) {
                val aRad = Math.toRadians((baseAngle + i * 60.0))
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
                    colors = sphereFillColors,
                    center = Offset(cx, cy - sphereR * 0.24f),
                    radius = sphereR * 1.25f,
                ),
                radius = sphereR,
                center = center,
            )
            drawCircle(
                brush = Brush.linearGradient(
                    colors = sphereStrokeColors,
                    start = Offset(cx - sphereR, cy - sphereR),
                    end = Offset(cx + sphereR, cy + sphereR),
                ),
                radius = sphereR,
                center = center,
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
            val cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)

            for (i in 0 until barCount) {
                val p = phase + i * 0.58f
                val w = FILAMENT_WEIGHTS[i]
                val factor = when (state) {
                    AssistantState.IDLE -> {
                        val b = ((sin(p * 0.9f) + 1f) * 0.5f)
                        0.11f + b * 0.22f * w
                    }
                    AssistantState.THINKING -> {
                        val wave = ((sin(phase * 2.8f - i * 0.72f) + 1f) * 0.5f)
                        0.18f + wave * 0.66f * w
                    }
                    AssistantState.LISTENING -> {
                        val ripple = ((sin(p * 2.6f) + 1f) * 0.5f)
                        (0.18f + (smoothAmp * 0.76f + ripple * 0.24f) * w).coerceIn(0.14f, 1f)
                    }
                    AssistantState.SPEAKING -> {
                        val cadence = ((sin(p * 2.2f) + 1f) * 0.5f)
                        (0.20f + (smoothAmp * 0.70f + cadence * 0.28f) * w).coerceIn(0.16f, 1f)
                    }
                    AssistantState.AWAITING_CONFIRMATION -> {
                        val pulse = ((sin(phase * 1.6f) + 1f) * 0.5f)
                        0.22f + pulse * 0.38f * w
                    }
                    AssistantState.ERROR -> {
                        if (i == 3) 0.38f else 0.10f
                    }
                }

                val h = minH + (maxH - minH) * factor
                val x = startX + i * (barWidth + spacing)
                val topY = cy - h / 2f

                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = filamentColors,
                        startY = topY,
                        endY = topY + h,
                    ),
                    topLeft = Offset(x, topY),
                    size = Size(barWidth, h),
                    cornerRadius = cornerRadius,
                )
            }
        }
    }
}
