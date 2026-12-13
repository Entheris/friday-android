package com.friday.assistant.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.friday.assistant.ui.theme.FridayColors

enum class ControlSection(val label: String) {
    VOICE_AI("Voice & AI"),
    MEMORY("Memory"),
    TOOLS("Tools"),
}

/**
 * Clean unified Control Center reached via the top-right Settings icon, keeping the main FRIDAY HUD spotless.
 */
@Composable
fun ControlCenterScreen(
    uiState: FridayUiState,
    onBack: () -> Unit,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onSaveSecret: (String, String) -> Unit,
    onClearSecret: (String) -> Unit,
    onTestConnection: () -> Unit,
    onTestTwitch: () -> Unit,
    onFetchModels: () -> Unit,
    onFetchElevenLabsVoices: () -> Unit,
    onTestVoice: () -> Unit,
    onEnrollWakeWord: () -> Unit,
    onClearWakeWord: () -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onEnrollOwnerVoice: () -> Unit,
    onTestOwnerVoice: () -> Unit,
    onClearOwnerVoice: () -> Unit,
    onOpenNotificationAccessSettings: () -> Unit,
    onToggleLocationWeather: (Boolean) -> Unit,
    onShareDiagnostics: () -> Unit,
    onClearDiagnostics: () -> Unit,
    onAddFact: (String, String, String) -> Unit,
    onDeleteFact: (String) -> Unit,
    onAddNote: (String, String) -> Unit,
    onToggleNote: (String) -> Unit,
    onDeleteNote: (String) -> Unit,
    onExportJson: () -> Unit,
    onWipeAll: () -> Unit,
    onSaveWebhook: (CustomWebhookTool) -> Unit,
    onDeleteWebhook: (String) -> Unit,
) {
    var section by remember { mutableStateOf(ControlSection.VOICE_AI) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = FridayColors.TextPrimary)
            }
            Text("Settings", style = MaterialTheme.typography.headlineSmall, color = FridayColors.TextPrimary)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ControlSection.entries.forEach { item ->
                FilterChip(
                    selected = section == item,
                    onClick = { section = item },
                    label = { Text(item.label) },
                )
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            AnimatedContent(
                targetState = section,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                label = "control_section_transition",
            ) { currentSection ->
                when (currentSection) {
                    ControlSection.VOICE_AI -> SettingsDiagnosticsScreen(
                    uiState = uiState,
                    onUpdateSettings = onUpdateSettings,
                    onSaveSecret = onSaveSecret,
                    onClearSecret = onClearSecret,
                    onTestConnection = onTestConnection,
                    onTestTwitch = onTestTwitch,
                    onFetchModels = onFetchModels,
                    onFetchElevenLabsVoices = onFetchElevenLabsVoices,
                    onTestVoice = onTestVoice,
                    onEnrollWakeWord = onEnrollWakeWord,
                    onClearWakeWord = onClearWakeWord,
                    onToggleWakeWord = onToggleWakeWord,
                    onEnrollOwnerVoice = onEnrollOwnerVoice,
                    onTestOwnerVoice = onTestOwnerVoice,
                    onClearOwnerVoice = onClearOwnerVoice,
                    onOpenNotificationAccessSettings = onOpenNotificationAccessSettings,
                    onToggleLocationWeather = onToggleLocationWeather,
                    onShareDiagnostics = onShareDiagnostics,
                    onClearDiagnostics = onClearDiagnostics,
                )

                ControlSection.MEMORY -> MemoryVaultScreen(
                    uiState = uiState,
                    onAddFact = onAddFact,
                    onDeleteFact = onDeleteFact,
                    onAddNote = onAddNote,
                    onToggleNote = onToggleNote,
                    onDeleteNote = onDeleteNote,
                    onExportJson = onExportJson,
                    onWipeAll = onWipeAll,
                )

                ControlSection.TOOLS -> ToolsHubScreen(
                    uiState = uiState,
                    onUpdateSettings = onUpdateSettings,
                    onSaveWebhook = onSaveWebhook,
                    onDeleteWebhook = onDeleteWebhook,
                )
                }
            }
        }
    }
}
