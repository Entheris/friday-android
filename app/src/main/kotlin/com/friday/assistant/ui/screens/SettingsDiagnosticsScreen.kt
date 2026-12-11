package com.friday.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.friday.assistant.FridayUiState
import com.friday.assistant.core.brain.GeminiReasoningEngine
import com.friday.assistant.core.brain.OpenAiCompatibleReasoningEngine
import com.friday.assistant.core.common.AiProviderType
import com.friday.assistant.core.common.AssistantSettings
import com.friday.assistant.core.common.VoiceLockStrictness
import com.friday.assistant.core.memory.SecretKeys
import com.friday.assistant.core.voice.OwnerVoiceprintStore
import com.friday.assistant.ui.theme.FridayColors

@Composable
fun SettingsDiagnosticsScreen(
    uiState: FridayUiState,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onSaveSecret: (String, String) -> Unit,
    onClearSecret: (String) -> Unit,
    onTestConnection: () -> Unit,
    onFetchModels: () -> Unit,
    onTestVoice: () -> Unit,
    onEnrollWakeWord: () -> Unit,
    onClearWakeWord: () -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onEnrollOwnerVoice: () -> Unit,
    onTestOwnerVoice: () -> Unit,
    onClearOwnerVoice: () -> Unit,
    onOpenNotificationAccessSettings: () -> Unit,
    onShareDiagnostics: () -> Unit,
    onClearDiagnostics: () -> Unit,
) {
    var geminiKeyDraft by remember { mutableStateOf("") }
    var openAiKeyDraft by remember { mutableStateOf("") }
    var twitchClientDraft by remember { mutableStateOf("") }
    var twitchTokenDraft by remember { mutableStateOf("") }
    var valorantKeyDraft by remember { mutableStateOf("") }
    var logsCopiedNotice by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 0. Owner Voice Lock (Your Voice Only)
        item {
            val sampleCount = uiState.ownerVoiceSamples.size
            val nextPrompt = OwnerVoiceprintStore.ENROLLMENT_PROMPTS[sampleCount % OwnerVoiceprintStore.ENROLLMENT_PROMPTS.size]
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(
                    1.dp,
                    if (uiState.settings.ownerVoiceLockEnabled) FridayColors.Emerald.copy(alpha = 0.65f) else FridayColors.CyanGlow.copy(alpha = 0.45f),
                ),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OWNER VOICE LOCK (YOUR VOICE ONLY)", style = MaterialTheme.typography.labelMedium, color = FridayColors.Emerald)
                    Text(
                        "On-device MFCC + pitch voiceprint verification (AES-256-GCM encrypted locally; zero enrollment audio leaves your phone). When enabled, FRIDAY rejects spoken commands & wake words from other voices.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FridayColors.TextSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Respond to my voice only", color = FridayColors.TextPrimary)
                            Text(
                                text = "Enrolled voiceprint samples: $sampleCount/${OwnerVoiceprintStore.MAX_SAMPLES} (3+ recommended)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (sampleCount >= 3) FridayColors.Emerald else FridayColors.Amber,
                            )
                        }
                        Switch(
                            checked = uiState.settings.ownerVoiceLockEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && sampleCount == 0) {
                                    onEnrollOwnerVoice()
                                } else {
                                    onUpdateSettings { it.copy(ownerVoiceLockEnabled = enabled) }
                                }
                            },
                        )
                    }

                    Surface(
                        color = FridayColors.HudSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, FridayColors.HudBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "ENROLLMENT PROMPT #${(sampleCount % OwnerVoiceprintStore.ENROLLMENT_PROMPTS.size) + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = FridayColors.CyanGlow,
                            )
                            Text(
                                text = "\"$nextPrompt\"",
                                style = MaterialTheme.typography.bodyMedium,
                                color = FridayColors.TextPrimary,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onEnrollOwnerVoice,
                            enabled = !uiState.isRecordingOwnerVoice,
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                        ) {
                            Text(if (uiState.isRecordingOwnerVoice) "Listening..." else "Record Voice Sample")
                        }
                        OutlinedButton(
                            onClick = onTestOwnerVoice,
                            enabled = !uiState.isRecordingOwnerVoice && sampleCount > 0,
                        ) {
                            Text("Test Voice", color = FridayColors.CyanSoft)
                        }
                    }

                    if (sampleCount > 0) {
                        OutlinedButton(onClick = onClearOwnerVoice) {
                            Text("Wipe Voiceprint", color = FridayColors.Crimson)
                        }
                    }

                    Text("Verification Strictness:", style = MaterialTheme.typography.labelSmall, color = FridayColors.TextMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        VoiceLockStrictness.entries.forEach { tier ->
                            FilterChip(
                                selected = uiState.settings.voiceLockStrictness == tier,
                                onClick = { onUpdateSettings { it.copy(voiceLockStrictness = tier) } },
                                label = { Text(tier.label) },
                            )
                        }
                    }

                    if (uiState.ownerVoiceStatus.isNotBlank()) {
                        Text(uiState.ownerVoiceStatus, style = MaterialTheme.typography.bodySmall, color = FridayColors.CyanSoft)
                    }

                    uiState.lastVoiceVerification?.let { v ->
                        Surface(
                            color = (if (v.isOwner) FridayColors.Emerald else FridayColors.Crimson).copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, (if (v.isOwner) FridayColors.Emerald else FridayColors.Crimson).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "${if (v.isOwner) "OWNER VERIFIED" else "VOICE REJECTED"} • Score: ${String.format("%.2f", v.similarityScore)} / ${String.format("%.2f", v.threshold)} • Pitch: ${String.format("%.0f", v.estimatedPitchHz)} Hz",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (v.isOwner) FridayColors.Emerald else FridayColors.Crimson,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }

                    Text(
                        "Honest security note: Acoustic MFCC + pitch verification strongly filters out other speakers in the room, but is not a cryptographic anti-replay biometric (a clear recording of your voice, very similar voices, or loud background noise may affect matching). Typed chat stays available as an accessible fallback, and consequential tools always keep SecurityPolicy confirmation.",
                        style = MaterialTheme.typography.labelSmall,
                        color = FridayColors.TextMuted,
                    )
                }
            }
        }

        // 1. AI Provider Setup (Zero hardcoded keys)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.CyanGlow.copy(alpha = 0.45f)),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("AI REASONING PROVIDER (BYOK)", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    Text(
                        "Recommended: Gemini API (native multimodal vision + tool calling over HTTPS, works on all Android 8+ phones without Play Services). Keys are encrypted via Android Keystore and never embedded in the APK.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FridayColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        AiProviderType.entries.forEach { provider ->
                            FilterChip(
                                selected = uiState.settings.providerType == provider,
                                onClick = { onUpdateSettings { it.copy(providerType = provider) } },
                                label = {
                                    Text(
                                        when (provider) {
                                            AiProviderType.GEMINI -> "Gemini (Best)"
                                            AiProviderType.OPENAI_COMPATIBLE -> "OpenAI / Ollama"
                                            AiProviderType.OFFLINE_ONLY -> "Offline Only"
                                        },
                                    )
                                },
                            )
                        }
                    }

                    when (uiState.settings.providerType) {
                        AiProviderType.GEMINI -> {
                            Text(
                                text = if (uiState.hasGeminiKey) "Status: Encrypted Gemini API key saved." else "Status: No Gemini API key saved yet.",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (uiState.hasGeminiKey) FridayColors.Emerald else FridayColors.Amber,
                            )
                            OutlinedTextField(
                                value = geminiKeyDraft,
                                onValueChange = { geminiKeyDraft = it },
                                label = { Text("Enter Gemini API Key (Google AI Studio)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (geminiKeyDraft.isNotBlank()) {
                                            onSaveSecret(SecretKeys.GEMINI_API_KEY, geminiKeyDraft)
                                            geminiKeyDraft = ""
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                                ) { Text("Save Key") }
                                if (uiState.hasGeminiKey) {
                                    OutlinedButton(onClick = { onClearSecret(SecretKeys.GEMINI_API_KEY) }) {
                                        Text("Remove Key", color = FridayColors.Crimson)
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = uiState.settings.geminiModel,
                                onValueChange = { m -> onUpdateSettings { it.copy(geminiModel = m) } },
                                label = { Text("Gemini Model ID") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val modelChoices = (uiState.discoveredModels + GeminiReasoningEngine.PRESET_MODELS).distinct().take(10)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                modelChoices.forEach { m ->
                                    FilterChip(
                                        selected = uiState.settings.geminiModel == m,
                                        onClick = { onUpdateSettings { it.copy(geminiModel = m) } },
                                        label = { Text(m) },
                                    )
                                }
                            }
                        }

                        AiProviderType.OPENAI_COMPATIBLE -> {
                            Text("Quick Provider Presets:", style = MaterialTheme.typography.labelSmall, color = FridayColors.TextMuted)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                OpenAiCompatibleReasoningEngine.PROVIDER_PRESETS.forEach { preset ->
                                    FilterChip(
                                        selected = uiState.settings.openAiBaseUrl.equals(preset.baseUrl, ignoreCase = true),
                                        onClick = {
                                            onUpdateSettings {
                                                it.copy(openAiBaseUrl = preset.baseUrl, openAiModel = preset.defaultModel)
                                            }
                                        },
                                        label = { Text(preset.label) },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = uiState.settings.openAiBaseUrl,
                                onValueChange = { u -> onUpdateSettings { it.copy(openAiBaseUrl = u) } },
                                label = { Text("Base URL (OpenAI, OpenRouter, Groq, or Local Ollama)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = uiState.settings.openAiModel,
                                onValueChange = { m -> onUpdateSettings { it.copy(openAiModel = m) } },
                                label = { Text("Model ID (e.g. gpt-4o-mini, llama-3.3-70b-versatile)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (uiState.discoveredModels.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                    uiState.discoveredModels.take(12).forEach { m ->
                                        FilterChip(
                                            selected = uiState.settings.openAiModel == m,
                                            onClick = { onUpdateSettings { it.copy(openAiModel = m) } },
                                            label = { Text(m) },
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = openAiKeyDraft,
                                onValueChange = { openAiKeyDraft = it },
                                label = { Text(if (uiState.hasOpenAiKey) "Replace API Key (key saved)" else "API Key (optional for local Ollama)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (openAiKeyDraft.isNotBlank()) {
                                            onSaveSecret(SecretKeys.OPENAI_API_KEY, openAiKeyDraft)
                                            openAiKeyDraft = ""
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                                ) { Text("Save Key") }
                                if (uiState.hasOpenAiKey) {
                                    OutlinedButton(onClick = { onClearSecret(SecretKeys.OPENAI_API_KEY) }) {
                                        Text("Remove", color = FridayColors.Crimson)
                                    }
                                }
                            }
                        }

                        AiProviderType.OFFLINE_ONLY -> {
                            Text(
                                "Offline mode active: zero AI network requests. Local tools (timers, alarms, flashlight, memory, notes, calculator, device status) remain available.",
                                style = MaterialTheme.typography.bodySmall,
                                color = FridayColors.TextSecondary,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onTestConnection) { Text("Test Connection", color = FridayColors.CyanGlow) }
                        if (uiState.settings.providerType != AiProviderType.OFFLINE_ONLY) {
                            OutlinedButton(onClick = onFetchModels) { Text("Fetch Models", color = FridayColors.CyanSoft) }
                        }
                    }
                    if (uiState.connectionTestStatus.isNotBlank()) {
                        Text(uiState.connectionTestStatus, style = MaterialTheme.typography.bodySmall, color = FridayColors.CyanSoft)
                    }
                }
            }
        }

        // 2. Persona, Voice & Wake-Word Enrollment
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PERSONA, VOICE & WAKE WORD", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    OutlinedTextField(
                        value = uiState.settings.userNickname,
                        onValueChange = { nick -> onUpdateSettings { it.copy(userNickname = nick) } },
                        label = { Text("How FRIDAY addresses you (e.g. boss)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Speak replies aloud (TTS)", color = FridayColors.TextPrimary)
                        Switch(
                            checked = uiState.settings.autoSpeakReplies,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(autoSpeakReplies = v) } },
                        )
                    }
                    Text("Speech Rate: ${String.format("%.2f", uiState.settings.ttsSpeechRate)}x", style = MaterialTheme.typography.labelSmall, color = FridayColors.TextSecondary)
                    Slider(
                        value = uiState.settings.ttsSpeechRate,
                        onValueChange = { r -> onUpdateSettings { it.copy(ttsSpeechRate = r) } },
                        valueRange = 0.7f..1.5f,
                    )
                    Text("Voice Pitch: ${String.format("%.2f", uiState.settings.ttsPitch)}", style = MaterialTheme.typography.labelSmall, color = FridayColors.TextSecondary)
                    Slider(
                        value = uiState.settings.ttsPitch,
                        onValueChange = { p -> onUpdateSettings { it.copy(ttsPitch = p) } },
                        valueRange = 0.75f..1.35f,
                    )
                    if (uiState.availableTtsVoices.isNotEmpty()) {
                        Text("Select Installed Voice (auto-prefers female en-IE/GB/US):", style = MaterialTheme.typography.labelSmall, color = FridayColors.TextMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            uiState.availableTtsVoices.take(8).forEach { v ->
                                FilterChip(
                                    selected = uiState.settings.ttsVoiceName == v.name,
                                    onClick = { onUpdateSettings { it.copy(ttsVoiceName = v.name) } },
                                    label = { Text(v.label) },
                                )
                            }
                        }
                    }
                    OutlinedButton(onClick = onTestVoice) { Text("Test FRIDAY Voice", color = FridayColors.CyanGlow) }

                    Spacer(Modifier.height(4.dp))
                    Text("ON-DEVICE WAKE WORD (${uiState.wakeWordTemplates.size}/5 ENROLLED)", style = MaterialTheme.typography.labelSmall, color = FridayColors.CyanSoft)
                    Text(
                        "Local acoustic template matcher (zero cloud audio). Best-effort foreground listening; uses extra battery when enabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FridayColors.TextMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onEnrollWakeWord,
                            enabled = !uiState.isEnrollingWakeWord,
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                        ) { Text(if (uiState.isEnrollingWakeWord) "Recording..." else "Record Sample") }
                        OutlinedButton(onClick = onClearWakeWord) { Text("Clear", color = FridayColors.Crimson) }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Foreground Wake-Word Listening", color = FridayColors.TextPrimary)
                        Switch(checked = uiState.settings.wakeWordEnabled, onCheckedChange = onToggleWakeWord)
                    }
                    if (uiState.wakeWordStatus.isNotBlank()) {
                        Text(uiState.wakeWordStatus, style = MaterialTheme.typography.bodySmall, color = FridayColors.CyanSoft)
                    }
                }
            }
        }

        // 3. Notification Access & Third-Party Credentials
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("NOTIFICATIONS & INTEGRATION CREDENTIALS", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Notification Context (Opt-In)", color = FridayColors.TextPrimary)
                            Text(
                                if (uiState.capabilities.hasNotificationListenerAccess) {
                                    "Android Notification Access: GRANTED (OTP auto-redacted)"
                                } else {
                                    "Android Notification Access: NOT GRANTED"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (uiState.capabilities.hasNotificationListenerAccess) FridayColors.Emerald else FridayColors.Amber,
                            )
                        }
                        Switch(
                            checked = uiState.settings.optInNotifications,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(optInNotifications = v) } },
                        )
                    }
                    OutlinedButton(onClick = onOpenNotificationAccessSettings) {
                        Text("Open Android Notification Access Settings", color = FridayColors.CyanGlow)
                    }

                    OutlinedTextField(
                        value = uiState.settings.defaultCity,
                        onValueChange = { c -> onUpdateSettings { it.copy(defaultCity = c) } },
                        label = { Text("Default Weather City") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        text = if (uiState.hasTwitchCreds) "Twitch: Credentials saved (encrypted)" else "Twitch: Not configured",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (uiState.hasTwitchCreds) FridayColors.Emerald else FridayColors.TextMuted,
                    )
                    OutlinedTextField(
                        value = twitchClientDraft,
                        onValueChange = { twitchClientDraft = it },
                        label = { Text("Twitch Client ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = twitchTokenDraft,
                        onValueChange = { twitchTokenDraft = it },
                        label = { Text("Twitch OAuth Access Token") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (twitchClientDraft.isNotBlank()) onSaveSecret(SecretKeys.TWITCH_CLIENT_ID, twitchClientDraft)
                            if (twitchTokenDraft.isNotBlank()) onSaveSecret(SecretKeys.TWITCH_ACCESS_TOKEN, twitchTokenDraft)
                            twitchClientDraft = ""
                            twitchTokenDraft = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.HudElevated, contentColor = FridayColors.CyanGlow),
                    ) { Text("Save Twitch Credentials") }

                    OutlinedTextField(
                        value = uiState.settings.valorantEndpointUrl,
                        onValueChange = { u -> onUpdateSettings { it.copy(valorantEndpointUrl = u) } },
                        label = { Text("Valorant Esports API Endpoint URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = valorantKeyDraft,
                        onValueChange = { valorantKeyDraft = it },
                        label = { Text(if (uiState.hasValorantKey) "Replace Valorant API Key (saved)" else "Valorant API Key (optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (valorantKeyDraft.isNotBlank()) {
                        Button(
                            onClick = {
                                onSaveSecret(SecretKeys.VALORANT_API_KEY, valorantKeyDraft)
                                valorantKeyDraft = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.HudElevated, contentColor = FridayColors.CyanGlow),
                        ) { Text("Save Valorant Key") }
                    }
                }
            }
        }

        // 4. Device Compatibility Matrix & OEM Advisory
        item {
            val caps = uiState.capabilities
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("DEVICE COMPATIBILITY MATRIX", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    Text("${caps.manufacturer} ${caps.model} • Android ${caps.androidRelease} (API ${caps.sdkInt})", color = FridayColors.TextPrimary)
                    Text("Supported range: Android 8.0 (API 26) through Android 16/17 (API 36+)", style = MaterialTheme.typography.labelSmall, color = FridayColors.TextMuted)
                    CompatRow("Microphone Hardware", caps.hasMicrophone)
                    CompatRow("System SpeechRecognizer", caps.hasSpeechRecognizer)
                    CompatRow("Text-to-Speech Engine", caps.hasTtsEngine)
                    CompatRow("Camera Hardware", caps.hasCamera)
                    CompatRow("Flashlight Hardware", caps.hasFlashlight)
                    CompatRow("Telephony (SMS / Dialer)", caps.hasTelephony)
                    CompatRow("Android 14+ Single-Use Projection Guard", caps.enforcesSingleUseMediaProjectionToken)
                    caps.oemAdvisory()?.let { advisory ->
                        Surface(
                            color = FridayColors.Amber.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, FridayColors.Amber.copy(alpha = 0.45f)),
                        ) {
                            Text(
                                text = "OEM Note: $advisory",
                                style = MaterialTheme.typography.bodySmall,
                                color = FridayColors.Amber,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            }
        }

        // 5. Diagnostics & Projection Log Exporter
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FridayColors.HudCard),
                border = BorderStroke(1.dp, FridayColors.HudBorder),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("DIAGNOSTICS & PROJECTION LOGS (${uiState.diagnosticEvents.size})", style = MaterialTheme.typography.labelMedium, color = FridayColors.CyanGlow)
                    Text(
                        "Secrets and API keys are automatically redacted from diagnostic logs before display or export.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FridayColors.TextMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val text = uiState.diagnosticEvents.joinToString("\n") { e ->
                                    "[${e.level.name}] ${e.tag}: ${e.message}"
                                }.ifBlank { "No diagnostic events logged yet." }
                                clipboard.setText(AnnotatedString(text))
                                logsCopiedNotice = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.CyanGlow, contentColor = FridayColors.VoidBlack),
                        ) { Text(if (logsCopiedNotice) "Copied!" else "Copy Logs") }
                        OutlinedButton(onClick = onShareDiagnostics) { Text("Share", color = FridayColors.CyanGlow) }
                        OutlinedButton(onClick = {
                            logsCopiedNotice = false
                            onClearDiagnostics()
                        }) { Text("Clear", color = FridayColors.TextSecondary) }
                    }
                    uiState.diagnosticEvents.takeLast(12).reversed().forEach { ev ->
                        Text(
                            text = "[${ev.level.name}] ${ev.tag}: ${ev.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = when (ev.level.name) {
                                "ERROR" -> FridayColors.Crimson
                                "WARN" -> FridayColors.Amber
                                else -> FridayColors.TextSecondary
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompatRow(label: String, available: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = FridayColors.TextSecondary)
        Text(
            text = if (available) "AVAILABLE" else "FALLBACK / ABSENT",
            style = MaterialTheme.typography.labelSmall,
            color = if (available) FridayColors.Emerald else FridayColors.Amber,
        )
    }
}
