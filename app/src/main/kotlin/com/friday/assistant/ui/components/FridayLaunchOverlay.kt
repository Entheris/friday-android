package com.friday.assistant.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.friday.assistant.ui.theme.FridayColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cinematic Stark / FRIDAY holographic neural core initialization animation on cold launch.
 * Total sequence ~1.35s, dynamically tinted to the user's active theme, and dismissible on tap.
 */
@Composable
fun FridayLaunchOverlay(
    onFinished: () -> Unit,
) {
    val coreScale = remember { Animatable(0.22f) }
    val ringRotation = remember { Animatable(-110f) }
    val shockwave = remember { Animatable(0f) }
    val filamentIgnition = remember { Animatable(0f) }
    val wordmarkProgress = remember { Animatable(0f) }
    val exitAlpha = remember { Animatable(1f) }
    val exitScale = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        // Phase 1: Singularity bloom + shockwave pulse + orbital lock-in
        launch {
            coreScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
            )
        }
        launch {
            shockwave.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
            )
        }
        launch {
            ringRotation.animateTo(
                targetValue = 72f,
                animationSpec = tween(durationMillis = 1050, easing = LinearEasing),
            )
        }
        launch {
            delay(180)
            filamentIgnition.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
            )
        }
        launch {
            delay(280)
            wordmarkProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
            )
        }

        // Hold crisp peak briefly, then glide smoothly into the live HUD
        delay(980)
        launch {
            exitScale.animateTo(1.07f, tween(340, easing = FastOutSlowInEasing))
        }
        exitAlpha.animateTo(0f, tween(340, easing = FastOutSlowInEasing))
        onFinished()
    }

    val accent = FridayColors.Accent
    val accentSecondary = FridayColors.AccentSecondary
    val accentSoft = FridayColors.AccentSoft
    val ambientGlow = FridayColors.AmbientGlow
    val voidBlack = FridayColors.VoidBlack
    val hudSurface = FridayColors.HudSurface

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = exitAlpha.value
                scaleX = exitScale.value
                scaleY = exitScale.value
            }
            .background(voidBlack)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onFinished,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Full-screen radial shockwave & nebula ignition canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height * 0.44f
            val sw = shockwave.value

            // Blooming space-nebula aura
            val nebulaR = size.minDimension * (0.45f + sw * 0.48f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ambientGlow.copy(alpha = (0.34f * coreScale.value).coerceIn(0f, 0.36f)),
                        accentSecondary.copy(alpha = 0.12f * coreScale.value),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy),
                    radius = nebulaR,
                ),
                radius = nebulaR,
                center = Offset(cx, cy),
            )

            // Twin expanding holographic shockwave rings
            if (sw > 0.02f && sw < 0.99f) {
                val r1 = size.minDimension * (0.14f + sw * 0.56f)
                val alpha1 = ((1f - sw) * 0.55f).coerceIn(0f, 0.55f)
                drawCircle(
                    color = accentSoft.copy(alpha = alpha1),
                    radius = r1,
                    center = Offset(cx, cy),
                    style = Stroke(width = (2.2f * (1f - sw * 0.6f)).dp.toPx()),
                )

                val sw2 = ((sw - 0.16f) / 0.84f).coerceIn(0f, 1f)
                if (sw2 > 0f) {
                    val r2 = size.minDimension * (0.12f + sw2 * 0.42f)
                    val alpha2 = ((1f - sw2) * 0.36f).coerceIn(0f, 0.36f)
                    drawCircle(
                        color = accent.copy(alpha = alpha2),
                        radius = r2,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.4.dp.toPx()),
                    )
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // Igniting Holographic Neural Core Emblem
            Canvas(
                modifier = Modifier
                    .size(216.dp)
                    .graphicsLayer {
                        scaleX = coreScale.value
                        scaleY = coreScale.value
                    },
            ) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val dim = size.minDimension
                val deg = ringRotation.value
                val ign = filamentIgnition.value

                // Outer holographic telemetry ring + sweep arcs
                val outerR = dim * 0.44f
                val outerRect = Size(outerR * 2f, outerR * 2f)
                val outerTL = Offset(cx - outerR, cy - outerR)
                drawCircle(
                    color = accent.copy(alpha = 0.20f),
                    radius = outerR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(Color.Transparent, accent.copy(alpha = 0.9f), accentSoft, Color.Transparent),
                        center = Offset(cx, cy),
                    ),
                    startAngle = deg,
                    sweepAngle = 115f,
                    useCenter = false,
                    topLeft = outerTL,
                    size = outerRect,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = accentSecondary.copy(alpha = 0.78f),
                    startAngle = deg + 180f,
                    sweepAngle = 72f,
                    useCenter = false,
                    topLeft = outerTL,
                    size = outerRect,
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                )

                // Counter-rotating precision dashed orbital ring + twin luminous sparks
                val midR = dim * 0.37f
                drawCircle(
                    color = accentSoft.copy(alpha = 0.34f),
                    radius = midR,
                    center = Offset(cx, cy),
                    style = Stroke(
                        width = 1.1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dim * 0.025f, dim * 0.044f), -deg * 1.4f),
                    ),
                )
                for (k in 0..1) {
                    val rad = Math.toRadians((-deg * 1.3 + k * 180.0))
                    val nx = cx + (midR * cos(rad)).toFloat()
                    val ny = cy + (midR * sin(rad)).toFloat()
                    drawCircle(
                        color = if (k == 0) accentSoft else accent,
                        radius = 3.dp.toPx(),
                        center = Offset(nx, ny),
                    )
                }

                // Inner smoked frosted neural sphere
                val sphereR = dim * 0.31f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentSecondary.copy(alpha = 0.38f * ign + 0.14f),
                            hudSurface.copy(alpha = 0.94f),
                            hudSurface.copy(alpha = 0.98f),
                        ),
                        center = Offset(cx, cy - sphereR * 0.2f),
                        radius = sphereR * 1.25f,
                    ),
                    radius = sphereR,
                    center = Offset(cx, cy),
                )
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(accentSoft.copy(alpha = 0.65f), accent.copy(alpha = 0.35f), accentSecondary.copy(alpha = 0.55f)),
                        start = Offset(cx - sphereR, cy - sphereR),
                        end = Offset(cx + sphereR, cy + sphereR),
                    ),
                    radius = sphereR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.4.dp.toPx()),
                )

                // 7 symmetrically igniting ice-violet plasma filaments
                val barCount = 7
                val barWidth = (dim * 0.030f).coerceIn(3.dp.toPx(), 5.5.dp.toPx())
                val spacing = barWidth * 1.12f
                val totalW = barCount * barWidth + (barCount - 1) * spacing
                val startX = cx - totalW / 2f
                val weights = floatArrayOf(0.32f, 0.58f, 0.84f, 1.0f, 0.84f, 0.58f, 0.32f)
                val maxH = sphereR * 1.22f

                for (i in 0 until barCount) {
                    val distFromCenter = kotlin.math.abs(i - 3) / 3f
                    val staggered = ((ign - distFromCenter * 0.25f) / 0.75f).coerceIn(0f, 1f)
                    val h = (barWidth * 1.2f) + (maxH * weights[i] - barWidth) * staggered
                    val x = startX + i * (barWidth + spacing)
                    val topY = cy - h / 2f
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(accentSoft, accent, accentSecondary),
                            startY = topY,
                            endY = topY + h,
                        ),
                        topLeft = Offset(x, topY),
                        size = Size(barWidth, h),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            val wp = wordmarkProgress.value
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.graphicsLayer {
                    alpha = wp
                    translationY = (1f - wp) * 26f
                },
            ) {
                Text(
                    text = "FRIDAY",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 24.sp,
                        letterSpacing = (2.5f + wp * 5.5f).sp,
                    ),
                    color = FridayColors.TextPrimary,
                )
                Text(
                    text = "NEURAL CORE ONLINE",
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 2.4.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = accent.copy(alpha = 0.85f),
                )
            }
        }
    }
}
