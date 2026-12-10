package com.friday.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.friday.assistant.FridayUiState
import com.friday.assistant.ui.theme.FridayColors

/**
 * Live Philippines & World Monitor HUD inspired by the FRIDAY demo video.
 * Defaults to Bacolod City weather (changeable to any city) and Philippines-focused RSS feeds (GMA, Inquirer, Rappler, Philstar + BBC Asia).
 */
@Composable
fun WorldMonitorScreen(
    uiState: FridayUiState,
    onRefresh: () -> Unit,
    onToggleWorldMonitorOptIn: (Boolean) -> Unit,
    onToggleWeatherOptIn: (Boolean) -> Unit,
    onSelectWeatherCity: (String) -> Unit,
    onAskFridayAboutHeadline: (String) -> Unit,
) {
    var cityDraft by remember { mutableStateOf(uiState.settings.defaultCity) }
    var selectedCategory by remember { mutableStateOf("All") }

    LaunchedEffect(uiState.settings.defaultCity) {
        cityDraft = uiState.settings.defaultCity
    }

    val allHeadlines = uiState.worldMonitorSnapshot?.headlines.orEmpty()
    val categories = remember(allHeadlines) {
        listOf("All") + allHeadlines.map { it.category }.distinct()
    }
    val visibleHeadlines = remember(allHeadlines, selectedCategory) {
        if (selectedCategory == "All") allHeadlines else allHeadlines.filter { it.category == selectedCategory }
    }

    val presetCities = listOf("Bacolod City", "Manila", "Cebu City", "Iloilo City", "Davao City", "Tokyo")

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
                    Text("PH & WORLD MONITOR", style = MaterialTheme.typography.headlineSmall, color = FridayColors.TextPrimary)
                    Text(
                        "PHILIPPINES NEWS • ${uiState.settings.defaultCity.uppercase()} WEATHER",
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
                headlineCount = allHeadlines.size,
                feedsEnabled = uiState.settings.optInWorldMonitor,
            )
        }

        // Opt-in Controls + Weather City Selector
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("OPT-IN LIVE FEEDS", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Philippines & World RSS Feeds", color = FridayColors.TextPrimary)
                            Text("GMA News, Inquirer, Rappler, Philstar + BBC Asia (no key)", style = MaterialTheme.typography.bodySmall, color = FridayColors.TextMuted)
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
                            Text("Open-Meteo live forecast (no API key)", style = MaterialTheme.typography.bodySmall, color = FridayColors.TextMuted)
                        }
                        Switch(
                            checked = uiState.settings.optInWeather,
                            onCheckedChange = onToggleWeatherOptIn,
                        )
                    }

                    // Weather City Picker (Bacolod City default, or ANY city you type)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = cityDraft,
                            onValueChange = { cityDraft = it },
                            label = { Text("Weather City (any city)") },
                            leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null, tint = FridayColors.CyanGlow) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { onSelectWeatherCity(cityDraft) }),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { onSelectWeatherCity(cityDraft) },
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.HudElevated, contentColor = FridayColors.CyanGlow),
                        ) {
                            Text("Set")
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        presetCities.forEach { preset ->
                            FilterChip(
                                selected = uiState.settings.defaultCity.equals(preset, ignoreCase = true),
                                onClick = {
                                    cityDraft = preset
                                    onSelectWeatherCity(preset)
                                },
                                label = { Text(preset) },
                            )
                        }
                    }

                    if (uiState.settings.optInWorldMonitor || uiState.settings.optInWeather) {
                        Button(
                            onClick = onRefresh,
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Sync Live PH News & Weather")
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
                    border = BorderStroke(1.dp, FridayColors.CyanGlow.copy(alpha = 0.45f)),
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

        // Category Filter Chips (All / Philippines / Asia & World)
        if (categories.size > 1) {
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) },
                        )
                    }
                }
            }
        }

        // Live Headlines
        if (visibleHeadlines.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                    border = BorderStroke(1.dp, FridayColors.HudBorder),
                ) {
                    Text(
                        text = if (uiState.settings.optInWorldMonitor) {
                            "Tap Sync above to pull live headlines from GMA News, Inquirer, Rappler, Philstar, and BBC Asia."
                        } else {
                            "News feeds are opted out by default. Toggle Philippines & World RSS Feeds on to fetch live headlines."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = FridayColors.TextSecondary,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(visibleHeadlines) { h ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                    border = BorderStroke(1.dp, FridayColors.HudBorder),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = if (h.category == "Philippines") FridayColors.Emerald.copy(alpha = 0.2f) else FridayColors.CyanDim,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = h.category.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (h.category == "Philippines") FridayColors.Emerald else FridayColors.CyanSoft,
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
            .height(126.dp),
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
                // Highlight Philippines / Visayas telemetry focus node + Asia-Pacific & global nodes
                val nodes = listOf(
                    Offset(size.width * 0.76f, size.height * 0.56f) to FridayColors.Emerald, // Philippines / Bacolod
                    Offset(size.width * 0.84f, size.height * 0.36f) to FridayColors.CyanSoft, // East Asia
                    Offset(size.width * 0.52f, size.height * 0.38f) to FridayColors.CyanGlow, // Europe / MENA
                    Offset(size.width * 0.22f, size.height * 0.42f) to FridayColors.Amber,    // Americas
                )
                nodes.forEachIndexed { idx, (pt, color) ->
                    val alpha = if (feedsEnabled) 0.92f else 0.32f
                    val boost = if (idx == 0) 1.25f else 1f
                    drawCircle(color.copy(alpha = alpha * 0.26f), radius = (16 * boost).dp.toPx(), center = pt)
                    drawCircle(color.copy(alpha = alpha * 0.55f), radius = (9 * boost).dp.toPx(), center = pt, style = Stroke(width = 1.2.dp.toPx()))
                    drawCircle(color.copy(alpha = alpha), radius = (3.8f * boost).dp.toPx(), center = pt)
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp),
            ) {
                Text(
                    text = if (feedsEnabled) "PH + ASIA TELEMETRY • $headlineCount HEADLINES" else "PH + WORLD MONITOR STANDBY (OPT-IN OFF)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (feedsEnabled) FridayColors.Emerald else FridayColors.TextMuted,
                )
            }
        }
    }
}
