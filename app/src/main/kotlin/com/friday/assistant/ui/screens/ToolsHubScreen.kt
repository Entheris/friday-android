package com.friday.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.friday.assistant.FridayUiState
import com.friday.assistant.core.common.AssistantSettings
import com.friday.assistant.core.common.CustomWebhookTool
import com.friday.assistant.core.tools.ToolRiskLevel
import com.friday.assistant.ui.theme.FridayColors

@Composable
fun ToolsHubScreen(
    uiState: FridayUiState,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onSaveWebhook: (CustomWebhookTool) -> Unit,
    onDeleteWebhook: (String) -> Unit,
) {
    var hookName by remember { mutableStateOf("") }
    var hookDesc by remember { mutableStateOf("") }
    var hookUrl by remember { mutableStateOf("") }
    var hookMethod by remember { mutableStateOf("POST") }

    val optIns = uiState.settings.optInMap()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("TOOLS & AUTOMATIONS", style = MaterialTheme.typography.headlineSmall, color = FridayColors.TextPrimary)
            Text("SECURITY POLICY GATES & EXTENSIBLE WEBHOOK BRIDGE", style = MaterialTheme.typography.labelSmall, color = FridayColors.CyanGlow)
        }

        // Opt-In Integration Toggles
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OPT-IN NETWORK INTEGRATIONS", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    ToggleRow("Weather (Open-Meteo, no key)", uiState.settings.optInWeather) { v ->
                        onUpdateSettings { it.copy(optInWeather = v) }
                    }
                    ToggleRow("World Monitor RSS Feeds (no key)", uiState.settings.optInWorldMonitor) { v ->
                        onUpdateSettings { it.copy(optInWorldMonitor = v) }
                    }
                    ToggleRow("Web & Wikipedia Lookup (no key)", uiState.settings.optInWebSearch) { v ->
                        onUpdateSettings { it.copy(optInWebSearch = v) }
                    }
                    ToggleRow("Twitch Helix API (needs credentials in Settings)", uiState.settings.optInTwitch) { v ->
                        onUpdateSettings { it.copy(optInTwitch = v) }
                    }
                    ToggleRow("Valorant Esports Feed (needs endpoint in Settings)", uiState.settings.optInValorant) { v ->
                        onUpdateSettings { it.copy(optInValorant = v) }
                    }
                    ToggleRow("Custom Webhooks ('Do Anything' Bridge)", uiState.settings.optInWebhooks) { v ->
                        onUpdateSettings { it.copy(optInWebhooks = v) }
                    }
                }
            }
        }

        // Custom Webhook Builder ("Do Anything" Bridge)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.CyanGlow.copy(alpha = 0.4f)),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("CUSTOM WEBHOOK TOOL ('DO ANYTHING' BRIDGE)", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    Text(
                        "Connect FRIDAY to Home Assistant, n8n, PC scripts, or smart home endpoints. Every webhook run requires explicit confirmation via SecurityPolicy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FridayColors.TextSecondary,
                    )
                    OutlinedTextField(
                        value = hookName,
                        onValueChange = { hookName = it },
                        label = { Text("Tool Name (e.g. desk_lights)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = hookDesc,
                        onValueChange = { hookDesc = it },
                        label = { Text("Description") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = hookUrl,
                        onValueChange = { hookUrl = it },
                        label = { Text("URL (https://... or http://192.168.x.x/...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = hookMethod,
                        onValueChange = { hookMethod = it.uppercase() },
                        label = { Text("HTTP Method (POST / GET / PUT)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (hookName.isNotBlank() && hookUrl.isNotBlank()) {
                                onSaveWebhook(
                                    CustomWebhookTool(
                                        name = hookName.trim(),
                                        description = hookDesc.trim().ifEmpty { "Custom webhook automation" },
                                        url = hookUrl.trim(),
                                        method = hookMethod.trim().ifEmpty { "POST" },
                                    ),
                                )
                                hookName = ""
                                hookDesc = ""
                                hookUrl = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                    ) {
                        Text("Register Webhook Tool")
                    }
                }
            }
        }

        if (uiState.webhooks.isNotEmpty()) {
            items(uiState.webhooks, key = { it.id }) { hook ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                    border = BorderStroke(1.dp, FridayColors.HudBorder),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${hook.name} (${hook.method})", color = FridayColors.CyanSoft, style = MaterialTheme.typography.titleMedium)
                            Text(hook.url, style = MaterialTheme.typography.bodySmall, color = FridayColors.TextMuted)
                        }
                        IconButton(onClick = { onDeleteWebhook(hook.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete webhook", tint = FridayColors.Crimson)
                        }
                    }
                }
            }
        }

        // Registered Tool Registry Catalog
        item {
            Text("TOOL REGISTRY (${uiState.registeredTools.size} BUILT-IN)", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
        }

        items(uiState.registeredTools, key = { it.name }) { spec ->
            val capOk = spec.requiredCapability == null || uiState.capabilities.isAvailable(spec.requiredCapability!!)
            val optInOk = spec.optInKey == null || optIns[spec.optInKey] == true
            val badgeColor = when {
                !capOk -> FridayColors.Crimson
                !optInOk -> FridayColors.TextMuted
                spec.riskLevel == ToolRiskLevel.CONSEQUENTIAL_CONFIRM -> FridayColors.Amber
                else -> FridayColors.Emerald
            }
            val statusLabel = when {
                !capOk -> "UNAVAILABLE ON DEVICE"
                !optInOk -> "OPTED OUT"
                spec.riskLevel == ToolRiskLevel.CONSEQUENTIAL_CONFIRM -> "CONFIRM REQUIRED"
                else -> "READY"
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(spec.displayName, style = MaterialTheme.typography.titleMedium, color = FridayColors.TextPrimary)
                        Surface(
                            color = badgeColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(spec.description, style = MaterialTheme.typography.bodySmall, color = FridayColors.TextSecondary)
                    Text("id: ${spec.name} • category: ${spec.category}", style = MaterialTheme.typography.labelSmall, color = FridayColors.TextMuted)
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = FridayColors.TextPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
