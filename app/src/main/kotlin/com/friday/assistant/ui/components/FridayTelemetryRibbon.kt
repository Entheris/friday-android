package com.friday.assistant.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.friday.assistant.FridayUiState
import com.friday.assistant.core.common.FreshnessTimeFormatter
import com.friday.assistant.ui.theme.FridayColors
import java.util.Locale

/**
 * Minimalist Stark-inspired Live Tactical Telemetry strip & expandable systems overlay.
 * Displays 100% real Android hardware telemetry (battery, thermal, RAM, storage, network)
 * alongside live FRIDAY Neural Core latency & verification counters.
 */
@Composable
fun FridayTelemetryRibbon(
    uiState: FridayUiState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = uiState.telemetry
    val battText = if (t.batteryPercent >= 0) "${t.batteryPercent}%" else "--"
    val tempText = if (t.batteryTempC > 0f) String.format(Locale.US, "%.1f°C", t.batteryTempC) else ""
    val ramText = if (t.totalRamGb > 0f) String.format(Locale.US, "%.1fGB RAM", t.availableRamGb) else ""
    val latencyText = if (t.lastResponseLatencyMs > 0L) {
        if (t.lastResponseLatencyMs >= 1000L) {
            String.format(Locale.US, "%.1fs", t.lastResponseLatencyMs / 1000f)
        } else {
            "${t.lastResponseLatencyMs}ms"
        }
    } else {
        "Ready"
    }
    val battColor = when {
        t.isCharging -> FridayColors.Emerald
        t.batteryPercent in 0..20 -> FridayColors.Crimson
        t.batteryPercent in 21..35 -> FridayColors.Amber
        else -> FridayColors.AccentSoft
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Ultra-sleek semi-transparent telemetry micro-pill
        Surface(
            onClick = onToggleExpanded,
            color = FridayColors.GlassFill.copy(alpha = 0.52f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(
                width = 0.65.dp,
                color = if (expanded) FridayColors.Accent.copy(alpha = 0.45f) else FridayColors.HudBorder.copy(alpha = 0.65f),
            ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (t.isNetworkOnline) FridayColors.Emerald else FridayColors.Amber),
                )
                Text(
                    text = buildList {
                        add(if (t.isCharging) "⚡$battText" else battText)
                        if (tempText.isNotEmpty()) add(tempText)
                        add(t.networkLabel)
                        if (ramText.isNotEmpty()) add(ramText)
                        add(latencyText)
                    }.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        letterSpacing = 0.3.sp,
                    ),
                    color = FridayColors.TextSecondary.copy(alpha = 0.86f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse Telemetry" else "Expand Telemetry",
                    tint = FridayColors.AccentSoft.copy(alpha = 0.78f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        // Expandable Frosted Tactical Systems Panel
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(220)) + expandVertically(tween(240)),
            exit = fadeOut(tween(160)) + shrinkVertically(tween(200)),
        ) {
            Surface(
                color = FridayColors.HudCard.copy(alpha = 0.92f),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(0.85.dp, FridayColors.GlassBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "TACTICAL SYSTEMS TELEMETRY",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.2.sp,
                                ),
                                color = FridayColors.Accent,
                            )
                            Text(
                                text = "${uiState.capabilities.manufacturer} ${uiState.capabilities.model} · Android ${uiState.capabilities.androidRelease}",
                                style = MaterialTheme.typography.labelSmall,
                                color = FridayColors.TextMuted.copy(alpha = 0.85f),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Refresh Telemetry",
                                    tint = FridayColors.AccentSoft,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            IconButton(onClick = onToggleExpanded, modifier = Modifier.size(30.dp)) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Close Telemetry",
                                    tint = FridayColors.TextMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    // Row 1: Power & Thermals | RAM Headroom
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TelemetryTile(
                            icon = if (t.isCharging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                            label = "POWER",
                            value = battText,
                            detail = buildList {
                                add(if (t.isCharging) "Charging" else "On battery")
                                if (tempText.isNotEmpty()) add(tempText)
                            }.joinToString(" · "),
                            progress = if (t.batteryPercent >= 0) t.batteryPercent / 100f else 0f,
                            accent = battColor,
                            modifier = Modifier.weight(1f),
                        )
                        val usedRamFrac = if (t.totalRamGb > 0f) {
                            ((t.totalRamGb - t.availableRamGb) / t.totalRamGb).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        TelemetryTile(
                            icon = Icons.Default.Memory,
                            label = "MEMORY",
                            value = if (t.totalRamGb > 0f) String.format(Locale.US, "%.1f GB", t.availableRamGb) else "--",
                            detail = if (t.totalRamGb > 0f) String.format(Locale.US, "free of %.1f GB", t.totalRamGb) else "Unavailable",
                            progress = usedRamFrac,
                            accent = FridayColors.Accent,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Row 2: Storage & Network | Neural Core Link
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val usedStorageFrac = if (t.totalStorageGb > 0f) {
                            ((t.totalStorageGb - t.freeStorageGb) / t.totalStorageGb).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        TelemetryTile(
                            icon = if (t.isNetworkOnline) Icons.Default.Wifi else Icons.Default.WifiOff,
                            label = "LINK & STORAGE",
                            value = t.networkLabel,
                            detail = if (t.totalStorageGb > 0f) {
                                String.format(Locale.US, "%.0f GB free", t.freeStorageGb)
                            } else {
                                "Storage OK"
                            },
                            progress = usedStorageFrac,
                            accent = if (t.isNetworkOnline) FridayColors.Emerald else FridayColors.Amber,
                            modifier = Modifier.weight(1f),
                        )
                        TelemetryTile(
                            icon = Icons.Default.Bolt,
                            label = "NEURAL CORE",
                            value = latencyText,
                            detail = "${t.verifiedChecksSessionCount} live checks · ${uiState.settings.neuralVoiceName}",
                            progress = if (uiState.hasGeminiKey || uiState.hasOpenAiKey) 1f else 0.35f,
                            accent = Color(0xFF7DD3FC),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Semi-transparent freshness footer at bottom of telemetry panel
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onRefresh)
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Engine: ${uiState.settings.geminiModel}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = FridayColors.TextMuted.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = FreshnessTimeFormatter.formatCheckedAt(t.capturedAtMs),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = FridayColors.TextMuted.copy(alpha = 0.72f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryTile(
    icon: ImageVector,
    label: String,
    value: String,
    detail: String,
    progress: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val animProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(550),
        label = "telemetry_bar_$label",
    )

    Surface(
        color = FridayColors.GlassFill.copy(alpha = 0.75f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.65.dp, accent.copy(alpha = 0.22f)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, letterSpacing = 0.7.sp),
                    color = FridayColors.TextMuted.copy(alpha = 0.85f),
                    maxLines = 1,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                ),
                color = FridayColors.TextPrimary,
                maxLines = 1,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                color = FridayColors.TextSecondary.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(FridayColors.HudElevated),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animProgress.coerceAtLeast(0.05f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.55f), accent))),
                )
            }
        }
    }
}
