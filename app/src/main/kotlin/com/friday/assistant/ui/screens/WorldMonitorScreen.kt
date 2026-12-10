package com.friday.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.friday.assistant.FridayUiState
import com.friday.assistant.ui.theme.FridayColors

/**
 * Live World Monitor & Personal Briefing HUD inspired by the attached FRIDAY demo video.
 * All external feeds are strictly opt-in and powered by real open RSS + Open-Meteo APIs.
 */
@Composable
fun WorldMonitorScreen(
    uiState: FridayUiState,
    onRefresh: () -> Unit,
    onToggleWorldMonitorOptIn: (Boolean) -> Unit,
    onToggleWeatherOptIn: (Boolean) -> Unit,
    onAskFridayAboutHeadline: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("WORLD MONITOR", style = MaterialTheme.typography.headlineSmall, color = FridayColors.TextPrimary)
                    Text(
                        "OPT-IN GLOBAL BRIEFING & TELEMETRY",
                        style = MaterialTheme.typography.labelSmall,
                        color = FridayColors.CyanGlow,
                    )
                }
                if (uiState.isRefreshingMonitor) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), color = FridayColors.CyanGlow, strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh Monitor", tint = FridayColors.CyanGlow)
                    }
                }
            }
        }

        // Stylized World Telemetry Vector Radar Header
        item {
            WorldTelemetryCanvas(
                headlineCount = uiState.worldMonitorSnapshot?.headlines?.size ?: 0,
                feedsEnabled = uiState.settings.optInWorldMonitor,
            )
        }

        // Opt-in Controls Card (Network services strictly opt-in!)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OPT-IN LIVE FEEDS", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("World RSS Feeds", color = FridayColors.TextPrimary)
                            Text("Open BBC/NASA/Ars RSS feeds (no API key)", style = MaterialTheme.typography.bodySmall, color = FridayColors.TextMuted)
                        }
                        Switch(
                            checked = uiState.settings.optInWorldMonitor,
                            onCheckedChange = onToggleWorldMonitorOptIn,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Live Weather (${uiState.settings.defaultCity})", color = FridayColors.TextPrimary)
                            Text("Open-Meteo weather API (no API key)", style = MaterialTheme.typography.bodySmall, color = FridayColors.TextMuted)
                        }
                        Switch(
                            checked = uiState.settings.optInWeather,
                            onCheckedChange = onToggleWeatherOptIn,
                        )
                    }
                    if (uiState.settings.optInWorldMonitor || uiState.settings.optInWeather) {
                        Button(
                            onClick = onRefresh,
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Sync Live World & Weather Feed")
                        }
                    }
                }
            }
        }

        // Live Weather Card
        uiState.latestWeather?.let { w ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                    border = BorderStroke(1.dp, FridayColors.CyanGlow.copy(alpha = 0.4f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("WEATHER TELEMETRY", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                        Text(w.locationLabel, style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                        Text(w.toBriefString(), style = MaterialTheme.typography.bodyMedium, color = FridayColors.TextSecondary)
                    }
                }
            }
        }

        // Priority Notifications Preview (when opted in)
        if (uiState.recentNotifications.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                    border = BorderStroke(1.dp, FridayColors.HudBorder),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("PRIORITY NOTIFICATIONS (${uiState.recentNotifications.size})", style = MaterialTheme.typography.labelMedium, color = FridayColors.Emerald)
                        uiState.recentNotifications.take(4).forEach { n ->
                            Text(
                                text = "• ${n.title}: ${n.text}",
                                style = MaterialTheme.typography.bodySmall,
                                color = FridayColors.TextSecondary,
                            )
                        }
                    }
                }
            }
        }

        // Live World Headlines
        val headlines = uiState.worldMonitorSnapshot?.headlines.orEmpty()
        if (headlines.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                    border = BorderStroke(1.dp, FridayColors.HudBorder),
                ) {
                    Text(
                        text = if (uiState.settings.optInWorldMonitor) {
                            "Tap Sync above to pull live headlines from your configured RSS feeds."
                        } else {
                            "World Monitor feeds are opted out by default. Toggle World RSS Feeds on to fetch real headlines."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = FridayColors.TextSecondary,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(headlines) { h ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                    border = BorderStroke(1.dp, FridayColors.HudBorder),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = FridayColors.CyanDim,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = h.category.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = FridayColors.CyanSoft,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            Text(h.source, style = MaterialTheme.typography.labelSmall, color = FridayColors.TextMuted)
                        }
                        Text(h.title, style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                        if (h.summary.isNotBlank()) {
                            Text(h.summary, style = MaterialTheme.typography.bodySmall, color = FridayColors.TextSecondary)
                        }
                        Button(
                            onClick = { onAskFridayAboutHeadline("Summarize and give me context on this headline: ${h.title}") },
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.HudElevated, contentColor = FridayColors.CyanGlow),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text("Brief me on this", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldTelemetryCanvas(headlineCount: Int, feedsEnabled: Boolean) {
    Surface(
        color = FridayColors.HudSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, FridayColors.HudBorder),
        modifier = Modifier
            .fillMaxWidth()
            .height(132.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val gridColor = FridayColors.HudBorder.copy(alpha = 0.55f)
                val stepX = size.width / 10f
                val stepY = size.height / 5f
                for (i in 1..9) {
                    drawLine(gridColor, Offset(i * stepX, 0f), Offset(i * stepX, size.height), strokeWidth = 1f)
                }
                for (j in 1..4) {
                    drawLine(gridColor, Offset(0f, j * stepY), Offset(size.width, j * stepY), strokeWidth = 1f)
                }
                // Stylized global signal nodes (Americas, Europe, Middle East, Asia-Pacific, Orbit)
                val nodes = listOf(
                    Offset(size.width * 0.22f, size.height * 0.42f) to FridayColors.CyanGlow,
                    Offset(size.width * 0.48f, size.height * 0.34f) to FridayColors.CyanSoft,
                    Offset(size.width * 0.58f, size.height * 0.52f) to FridayColors.Amber,
                    Offset(size.width * 0.78f, size.height * 0.48f) to FridayColors.Emerald,
                    Offset(size.width * 0.85f, size.height * 0.25f) to FridayColors.CyanGlow,
                )
                nodes.forEach { (pt, color) ->
                    val alpha = if (feedsEnabled) 0.9f else 0.3f
                    drawCircle(color.copy(alpha = alpha * 0.25f), radius = 16.dp.toPx(), center = pt)
                    drawCircle(color.copy(alpha = alpha * 0.5f), radius = 9.dp.toPx(), center = pt, style = Stroke(width = 1.2.dp.toPx()))
                    drawCircle(color.copy(alpha = alpha), radius = 3.5.dp.toPx(), center = pt)
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp),
            ) {
                Text(
                    text = if (feedsEnabled) "LIVE TELEMETRY • $headlineCount HEADLINES" else "TELEMETRY STANDBY (OPT-IN OFF)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (feedsEnabled) FridayColors.CyanGlow else FridayColors.TextMuted,
                )
            }
        }
    }
}
