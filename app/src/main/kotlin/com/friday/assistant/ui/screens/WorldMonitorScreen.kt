package com.friday.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.friday.assistant.FridayUiState
import com.friday.assistant.ui.theme.FridayColors

/**
 * Minimalist Editorial Briefing view: Bacolod City (or any city) Weather + Philippines-focused News.
 */
@Composable
fun WorldMonitorScreen(
    uiState: FridayUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onToggleWorldMonitorOptIn: (Boolean) -> Unit,
    onToggleWeatherOptIn: (Boolean) -> Unit,
    onSelectWeatherCity: (String) -> Unit,
    onAskFridayAboutHeadline: (String) -> Unit,
) {
    var editingCity by remember { mutableStateOf(false) }
    var cityDraft by remember { mutableStateOf(uiState.settings.defaultCity) }
    var selectedCategory by remember { mutableStateOf("All") }

    LaunchedEffect(uiState.settings.defaultCity) {
        cityDraft = uiState.settings.defaultCity
    }

    val allHeadlines = remember(uiState.worldMonitorSnapshot, uiState.gamingSnapshot) {
        uiState.worldMonitorSnapshot?.headlines.orEmpty() + uiState.gamingSnapshot?.headlines.orEmpty()
    }
    val freeDrops = uiState.gamingSnapshot?.freeDrops.orEmpty()
    val steamHighlights = uiState.gamingSnapshot?.steamHighlights.orEmpty()
    val valorantLines = remember(uiState.valorantPulseSummary) {
        uiState.valorantPulseSummary
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.startsWith("Valorant Live Patch") || it.startsWith("- ") }
            ?.take(4)
            ?.toList()
            .orEmpty()
    }
    val categories = remember(allHeadlines, freeDrops, steamHighlights, valorantLines) {
        val base = allHeadlines.map { it.category }.distinct().toMutableList()
        if ((freeDrops.isNotEmpty() || steamHighlights.isNotEmpty() || valorantLines.isNotEmpty()) && "Gaming" !in base) {
            base.add("Gaming")
        }
        listOf("All") + base
    }
    val visibleHeadlines = remember(allHeadlines, selectedCategory) {
        if (selectedCategory == "All") allHeadlines else allHeadlines.filter { it.category == selectedCategory }
    }
    val presetCities = listOf("Bacolod City", "Manila", "Cebu City", "Iloilo City", "Davao City", "Tokyo")
    val feedsEnabled = uiState.settings.optInWorldMonitor || uiState.settings.optInWeather || uiState.settings.optInGamingCommunity

    LaunchedEffect(feedsEnabled) {
        if (feedsEnabled && (uiState.worldMonitorSnapshot == null || uiState.gamingSnapshot == null) && !uiState.isRefreshingMonitor) {
            onRefresh()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Minimal Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = FridayColors.TextPrimary)
                }
                Text("Briefing", style = MaterialTheme.typography.headlineSmall, color = FridayColors.TextPrimary)
            }
            if (uiState.isRefreshingMonitor) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(end = 14.dp)
                        .size(20.dp),
                    color = FridayColors.Accent,
                    strokeWidth = 2.dp,
                )
            } else {
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = FridayColors.Accent)
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Single clean opt-in activation card when feeds are off
            if (!feedsEnabled) {
                item {
                    Surface(
                        color = FridayColors.HudCard,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Live Weather & Philippines News", style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                            Text(
                                "Opt in to pull live ${uiState.settings.defaultCity} forecasts from Open-Meteo and headlines from Visayan Daily Star, Digicast Negros, GMA News, Inquirer, Rappler, Philstar, and BBC Asia. No API key required.",
                                style = MaterialTheme.typography.bodySmall,
                                color = FridayColors.TextSecondary,
                            )
                            Button(
                                onClick = {
                                    onToggleWeatherOptIn(true)
                                    onToggleWorldMonitorOptIn(true)
                                    onRefresh()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Enable Live Briefing")
                            }
                        }
                    }
                }
            } else {
                // Hero Weather Card (tap city to switch to any city)
                item {
                    Surface(
                        color = FridayColors.HudCard,
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { editingCity = !editingCity },
                                ) {
                                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = FridayColors.Accent, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = uiState.latestWeather?.locationLabel ?: uiState.settings.defaultCity,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = FridayColors.TextPrimary,
                                    )
                                }
                                Text(
                                    text = if (editingCity) "Done" else "Change",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = FridayColors.AccentSoft,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.clickable { editingCity = !editingCity },
                                )
                            }

                            val w = uiState.latestWeather
                            if (w != null) {
                                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "${String.format("%.0f", w.temperatureC)}°",
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            fontSize = 44.sp,
                                            lineHeight = 48.sp,
                                            fontWeight = FontWeight.Light,
                                        ),
                                        color = FridayColors.TextPrimary,
                                    )
                                    Column(modifier = Modifier.padding(bottom = 6.dp)) {
                                        Text(w.condition, style = MaterialTheme.typography.titleMedium, color = FridayColors.AccentSoft)
                                        Text(
                                            text = "Feels ${String.format("%.0f", w.apparentTempC)}° · Humidity ${w.humidityPercent}% · Wind ${String.format("%.0f", w.windKmh)} km/h",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = FridayColors.TextSecondary,
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "Tap refresh to load live weather for ${uiState.settings.defaultCity}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = FridayColors.TextMuted,
                                )
                            }

                            if (editingCity) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = cityDraft,
                                        onValueChange = { cityDraft = it },
                                        placeholder = { Text("Enter any city…") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(
                                            onDone = {
                                                onSelectWeatherCity(cityDraft)
                                                editingCity = false
                                            },
                                        ),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Button(
                                        onClick = {
                                            onSelectWeatherCity(cityDraft)
                                            editingCity = false
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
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
                                                editingCity = false
                                            },
                                            label = { Text(preset) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Category filter chips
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

                // Valorant Live Pulse Card when viewing Gaming or All
                if ((selectedCategory == "Gaming" || selectedCategory == "All") && valorantLines.isNotEmpty()) {
                    item(key = "valorant_live_pulse") {
                        Surface(
                            onClick = { onAskFridayAboutHeadline("Give me the full Valorant patch, roster news, and upcoming VCT matches breakdown") },
                            color = FridayColors.GlassFill,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(0.75.dp, FridayColors.GlassBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Valorant · Live Patch & VCT Pulse", style = MaterialTheme.typography.titleMedium, color = FridayColors.Accent)
                                valorantLines.forEach { line ->
                                    Text(
                                        text = line.removePrefix("- "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (line.startsWith("Valorant Live Patch")) FridayColors.AccentSoft else FridayColors.TextSecondary,
                                    )
                                }
                            }
                        }
                    }
                }

                // Gaming Community Highlights (Free Game Drops + Steam PH Deals) when viewing Gaming or All
                if ((selectedCategory == "Gaming" || selectedCategory == "All") && (freeDrops.isNotEmpty() || steamHighlights.isNotEmpty())) {
                    item(key = "gaming_hub_card") {
                        Surface(
                            color = FridayColors.GlassFill,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(0.75.dp, FridayColors.GlassBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Gaming Hub · Live Drops & Steam PH", style = MaterialTheme.typography.titleMedium, color = FridayColors.Accent)
                                freeDrops.take(3).forEach { drop ->
                                    val worth = if (drop.worth.isNotBlank() && drop.worth != "N/A") " · Free (was ${drop.worth})" else " · Free"
                                    Text(
                                        text = "FREE · ${drop.title} (${drop.platforms})$worth",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = FridayColors.Emerald,
                                        modifier = Modifier.clickable {
                                            onAskFridayAboutHeadline("Tell me about the free game giveaway: ${drop.title}")
                                        },
                                    )
                                }
                                steamHighlights.take(3).forEach { item ->
                                    val disc = if (item.discountPercent > 0) " (-${item.discountPercent}%)" else ""
                                    Text(
                                        text = "${item.section} · ${item.name} — ${item.priceDisplay}$disc",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = FridayColors.AccentSoft,
                                        modifier = Modifier.clickable {
                                            onAskFridayAboutHeadline("Tell me about ${item.name} on Steam right now")
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Clean Editorial Headlines
                if (visibleHeadlines.isEmpty()) {
                    item {
                        Text(
                            text = "Tap the refresh icon above to sync latest Bacolod, Philippines & Asia headlines.",
                            style = MaterialTheme.typography.bodySmall,
                            color = FridayColors.TextMuted,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                } else {
                    itemsIndexed(visibleHeadlines, key = { idx, h -> "$idx:${h.source}:${h.title}" }) { _, h ->
                        Surface(
                            onClick = { onAskFridayAboutHeadline("Summarize and give me context on this headline: ${h.title}") },
                            color = FridayColors.HudCard,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = h.category,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when (h.category) {
                                            "Bacolod & Negros" -> FridayColors.Emerald
                                            "Gaming" -> FridayColors.AccentSoft
                                            "Philippines" -> FridayColors.Accent
                                            else -> FridayColors.TextMuted
                                        },
                                    )
                                    Text("·", color = FridayColors.TextMuted)
                                    Text(h.source, style = MaterialTheme.typography.labelSmall, color = FridayColors.TextMuted)
                                }
                                Text(h.title, style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                                if (h.summary.isNotBlank()) {
                                    Text(h.summary, style = MaterialTheme.typography.bodySmall, color = FridayColors.TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
