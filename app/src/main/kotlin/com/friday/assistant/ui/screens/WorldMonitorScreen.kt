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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsEsports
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
    val valorantPatchLine = remember(uiState.valorantPulseSummary) {
        uiState.valorantPulseSummary
            ?.lineSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("Valorant Live Patch") }
            ?.removePrefix("Valorant Live Patch/Client:")
            ?.trim()
    }
    val valorantItems = remember(uiState.valorantPulseSummary) {
        uiState.valorantPulseSummary
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.startsWith("- ") }
            ?.map { it.removePrefix("- ").trim() }
            ?.take(4)
            ?.toList()
            .orEmpty()
    }
    val categories = remember(allHeadlines, freeDrops, steamHighlights, valorantItems) {
        val base = allHeadlines.map { it.category }.distinct().toMutableList()
        if ((freeDrops.isNotEmpty() || steamHighlights.isNotEmpty() || valorantItems.isNotEmpty()) && "Gaming" !in base) {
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

                // 1. Valorant Section — individual card per headline/match + compact live patch pill
                if ((selectedCategory == "Gaming" || selectedCategory == "All") && (valorantPatchLine != null || valorantItems.isNotEmpty())) {
                    item(key = "header_valorant") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.SportsEsports, contentDescription = null, tint = Color(0xFFF472B6), modifier = Modifier.size(16.dp))
                                Text("Valorant", style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                            }
                            if (valorantPatchLine != null) {
                                Surface(
                                    color = Color(0xFFF472B6).copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(
                                        text = valorantPatchLine.substringBefore("(").trim(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFF472B6),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    itemsIndexed(valorantItems, key = { idx, line -> "val_$idx:$line" }) { _, line ->
                        Surface(
                            onClick = { onAskFridayAboutHeadline("Give me full context on this Valorant update: $line") },
                            color = FridayColors.GlassFill,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(0.75.dp, Color(0xFFF472B6).copy(alpha = 0.28f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Surface(
                                    color = Color(0xFFF472B6).copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text(
                                        text = if (line.contains(" | ")) "MATCH" else "VLR",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFF472B6),
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    )
                                }
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                                    color = FridayColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                // 2. Free PC Game Giveaways — each free game in its own spacious card!
                if ((selectedCategory == "Gaming" || selectedCategory == "All") && freeDrops.isNotEmpty()) {
                    item(key = "header_free_drops") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.LocalOffer, contentDescription = null, tint = FridayColors.Emerald, modifier = Modifier.size(16.dp))
                            Text("Free PC Games", style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                        }
                    }
                    itemsIndexed(freeDrops.take(4), key = { idx, drop -> "drop_$idx:${drop.title}" }) { _, drop ->
                        Surface(
                            onClick = { onAskFridayAboutHeadline("Tell me about the free game giveaway: ${drop.title}") },
                            color = FridayColors.GlassFill,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(0.75.dp, FridayColors.Emerald.copy(alpha = 0.30f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = drop.title.replace(" Giveaway", "", ignoreCase = true),
                                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.5.sp),
                                        color = FridayColors.TextPrimary,
                                    )
                                    Text(
                                        text = drop.platforms,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = FridayColors.TextMuted,
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Surface(
                                        color = FridayColors.Emerald.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Text(
                                            text = "FREE",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = FridayColors.Emerald,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                    if (drop.worth.isNotBlank() && drop.worth != "N/A") {
                                        Text(
                                            text = "was ${drop.worth}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = FridayColors.TextMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Steam Philippines Deals — each game gets its own clean card with price & discount pill!
                if ((selectedCategory == "Gaming" || selectedCategory == "All") && steamHighlights.isNotEmpty()) {
                    item(key = "header_steam_deals") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.SportsEsports, contentDescription = null, tint = FridayColors.Accent, modifier = Modifier.size(16.dp))
                            Text("Steam Philippines", style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                        }
                    }
                    itemsIndexed(steamHighlights.take(4), key = { idx, item -> "steam_$idx:${item.name}" }) { _, deal ->
                        Surface(
                            onClick = { onAskFridayAboutHeadline("Tell me about ${deal.name} on Steam right now and whether the deal is worth it") },
                            color = FridayColors.GlassFill,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = deal.name,
                                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.5.sp),
                                        color = FridayColors.TextPrimary,
                                    )
                                    Text(
                                        text = deal.section,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = FridayColors.TextMuted,
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = deal.priceDisplay,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = FridayColors.AccentSoft,
                                    )
                                    if (deal.discountPercent > 0) {
                                        Surface(
                                            color = FridayColors.AccentDim,
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text(
                                                text = "-${deal.discountPercent}%",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = FridayColors.Accent,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Clean Editorial Headlines Section Header
                if (visibleHeadlines.isNotEmpty()) {
                    item(key = "header_headlines") {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (selectedCategory == "All") "Latest Headlines" else "$selectedCategory Headlines",
                            style = MaterialTheme.typography.titleMedium,
                            color = FridayColors.TextPrimary,
                        )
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
