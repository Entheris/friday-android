package com.friday.assistant.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.friday.assistant.FridayUiState
import com.friday.assistant.core.brain.GeminiReasoningEngine
import com.friday.assistant.core.brain.OpenAiCompatibleReasoningEngine
import com.friday.assistant.core.common.AiProviderType
import com.friday.assistant.core.common.AssistantSettings
import com.friday.assistant.core.common.ThemePreset
import com.friday.assistant.core.common.VoiceEngineMode
import com.friday.assistant.core.common.VoiceLockStrictness
import com.friday.assistant.core.memory.SecretKeys
import com.friday.assistant.core.voice.NeuralVoiceSynthesizer
import com.friday.assistant.core.voice.OwnerVoiceprintStore
import com.friday.assistant.ui.theme.FridayColors

@Composable
fun SettingsDiagnosticsScreen(
    uiState: FridayUiState,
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
) {
    var geminiKeyDraft by remember { mutableStateOf("") }
    var openAiKeyDraft by remember { mutableStateOf("") }
    var elevenLabsKeyDraft by remember { mutableStateOf("") }
    var twitchClientDraft by remember { mutableStateOf("") }
    var twitchTokenDraft by remember { mutableStateOf("") }
    var valorantKeyDraft by remember { mutableStateOf("") }
    var logsCopiedNotice by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FridayColors.VoidBlack)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 0. Live Appearance & Theme Switcher
        item {
            SettingsCard(title = "Appearance & Theme", accent = FridayColors.Accent) {
                Text(
                    "Switch FRIDAY's colorway instantly across the Neural Core HUD, glass cards, and briefing views.",
                    style = MaterialTheme.typography.bodySmall,
                    color = FridayColors.TextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    ThemePreset.entries.forEach { preset ->
                        val swatch = when (preset) {
                            ThemePreset.CYBER_VIOLET -> Color(0xFFA78BFA)
                            ThemePreset.ARC_CYAN -> Color(0xFF38BDF8)
                            ThemePreset.LIQUID_TITANIUM -> Color(0xFFE2E8F0)
                            ThemePreset.CRIMSON_TECH -> Color(0xFFFB7185)
                            ThemePreset.EMERALD_MATRIX -> Color(0xFF34D399)
                            ThemePreset.CYBER_PINK -> Color(0xFFF472B6)
                        }
                        FilterChip(
                            selected = uiState.settings.themePreset == preset,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onUpdateSettings { it.copy(themePreset = preset) }
                            },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(swatch),
                                )
                            },
                            label = { Text(preset.label) },
                        )
                    }
                }
            }
        }

        // 1. Natural FRIDAY Voice Pack
        item {
            SettingsCard(title = "Voice & Persona", accent = FridayColors.Accent) {
                Text(
                    "Choose ElevenLabs for cinema-grade human speech (works on Free + Paid tiers), Gemini/OpenAI Neural, or offline HD Device TTS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = FridayColors.TextSecondary,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    VoiceEngineMode.entries.forEach { mode ->
                        FilterChip(
                            selected = uiState.settings.voiceEngineMode == mode,
                            onClick = { onUpdateSettings { it.copy(voiceEngineMode = mode) } },
                            label = { Text(mode.label) },
                        )
                    }
                }

                when (uiState.settings.voiceEngineMode) {
                    VoiceEngineMode.ELEVENLABS_NEURAL -> {
                        Text(
                            text = if (uiState.hasElevenLabsKey) "Encrypted ElevenLabs key saved" else "Add your ElevenLabs API key (elevenlabs.io)",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.hasElevenLabsKey) FridayColors.Emerald else FridayColors.Amber,
                        )
                        OutlinedTextField(
                            value = elevenLabsKeyDraft,
                            onValueChange = { elevenLabsKeyDraft = it },
                            label = { Text("ElevenLabs API Key") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        ) {
                            Button(
                                onClick = {
                                    if (elevenLabsKeyDraft.isNotBlank()) {
                                        onSaveSecret(SecretKeys.ELEVENLABS_API_KEY, elevenLabsKeyDraft)
                                        elevenLabsKeyDraft = ""
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                                shape = RoundedCornerShape(14.dp),
                            ) { Text("Save Key") }
                            if (uiState.hasElevenLabsKey) {
                                OutlinedButton(onClick = onFetchElevenLabsVoices, shape = RoundedCornerShape(14.dp)) {
                                    Text("Refresh Voices", color = FridayColors.TextPrimary)
                                }
                                OutlinedButton(onClick = { onClearSecret(SecretKeys.ELEVENLABS_API_KEY) }, shape = RoundedCornerShape(14.dp)) {
                                    Text("Remove", color = FridayColors.Crimson)
                                }
                            }
                        }
                        if (uiState.elevenLabsStatus.isNotBlank()) {
                            Text(uiState.elevenLabsStatus, style = MaterialTheme.typography.labelSmall, color = FridayColors.AccentSoft)
                        }

                        Text("ElevenLabs Model", style = MaterialTheme.typography.labelMedium, color = FridayColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            NeuralVoiceSynthesizer.ELEVENLABS_MODELS.forEach { m ->
                                FilterChip(
                                    selected = uiState.settings.elevenLabsModelId == m.id,
                                    onClick = { onUpdateSettings { it.copy(elevenLabsModelId = m.id) } },
                                    label = { Text("${m.label} · ${m.tone}") },
                                )
                            }
                        }

                        val voiceChoices = remember(uiState.elevenLabsVoices) {
                            (uiState.elevenLabsVoices + NeuralVoiceSynthesizer.ELEVENLABS_VOICES)
                                .distinctBy { it.id }
                        }
                        Text("ElevenLabs Voice Pack", style = MaterialTheme.typography.labelMedium, color = FridayColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            voiceChoices.forEach { preset ->
                                FilterChip(
                                    selected = uiState.settings.elevenLabsVoiceId == preset.id,
                                    onClick = {
                                        onUpdateSettings {
                                            it.copy(
                                                elevenLabsVoiceId = preset.id,
                                                elevenLabsVoiceName = preset.label,
                                            )
                                        }
                                    },
                                    label = { Text("${preset.label} · ${preset.tone}") },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = uiState.settings.elevenLabsVoiceId,
                            onValueChange = { vid ->
                                onUpdateSettings {
                                    it.copy(
                                        elevenLabsVoiceId = vid.trim(),
                                        elevenLabsVoiceName = voiceChoices.firstOrNull { v -> v.id == vid.trim() }?.label ?: "Custom",
                                    )
                                }
                            },
                            label = { Text("Voice ID (or paste any ElevenLabs Voice ID)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    VoiceEngineMode.GEMINI_NEURAL -> {
                        Text("FRIDAY Neural Voice Pack", style = MaterialTheme.typography.labelMedium, color = FridayColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            NeuralVoiceSynthesizer.GEMINI_VOICES.forEach { preset ->
                                FilterChip(
                                    selected = uiState.settings.neuralVoiceName.equals(preset.id, ignoreCase = true),
                                    onClick = { onUpdateSettings { it.copy(neuralVoiceName = preset.id) } },
                                    label = { Text("${preset.label} · ${preset.tone}") },
                                )
                            }
                        }
                    }

                    VoiceEngineMode.OPENAI_NEURAL -> {
                        Text("OpenAI Neural Voice Pack", style = MaterialTheme.typography.labelMedium, color = FridayColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            NeuralVoiceSynthesizer.OPENAI_VOICES.forEach { preset ->
                                FilterChip(
                                    selected = uiState.settings.openAiVoiceName.equals(preset.id, ignoreCase = true),
                                    onClick = { onUpdateSettings { it.copy(openAiVoiceName = preset.id) } },
                                    label = { Text("${preset.label} · ${preset.tone}") },
                                )
                            }
                        }
                    }

                    VoiceEngineMode.SYSTEM_OFFLINE -> {
                        if (uiState.availableTtsVoices.isNotEmpty()) {
                            Text("Offline Device Voice", style = MaterialTheme.typography.labelMedium, color = FridayColors.TextSecondary)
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
                        Text("Rate ${String.format("%.2f", uiState.settings.ttsSpeechRate)}x", style = MaterialTheme.typography.labelSmall, color = FridayColors.TextMuted)
                        Slider(
                            value = uiState.settings.ttsSpeechRate,
                            onValueChange = { r -> onUpdateSettings { it.copy(ttsSpeechRate = r) } },
                            valueRange = 0.75f..1.4f,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = onTestVoice,
                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Preview Voice") }
                    if (uiState.activeVoiceStatus.isNotBlank()) {
                        Text(
                            text = uiState.activeVoiceStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = FridayColors.AccentSoft,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Speak replies aloud", color = FridayColors.TextPrimary)
                    Switch(
                        checked = uiState.settings.autoSpeakReplies,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(autoSpeakReplies = v) } },
                    )
                }

                OutlinedTextField(
                    value = uiState.settings.userNickname,
                    onValueChange = { nick -> onUpdateSettings { it.copy(userNickname = nick) } },
                    label = { Text("Nickname (e.g. boss)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 2. Owner Voice Lock
        item {
            val sampleCount = uiState.ownerVoiceSamples.size
            val nextPrompt = OwnerVoiceprintStore.ENROLLMENT_PROMPTS[sampleCount % OwnerVoiceprintStore.ENROLLMENT_PROMPTS.size]
            SettingsCard(
                title = "Owner Voice Lock",
                accent = if (uiState.settings.ownerVoiceLockEnabled) FridayColors.Emerald else FridayColors.Accent,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Respond to my voice only", color = FridayColors.TextPrimary)
                        Text(
                            "$sampleCount/${OwnerVoiceprintStore.MAX_SAMPLES} voiceprint samples enrolled (AES-256 encrypted locally)",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (sampleCount >= 3) FridayColors.Emerald else FridayColors.TextMuted,
                        )
                    }
                    Switch(
                        checked = uiState.settings.ownerVoiceLockEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled && sampleCount == 0) onEnrollOwnerVoice()
                            else onUpdateSettings { it.copy(ownerVoiceLockEnabled = enabled) }
                        },
                    )
                }

                Surface(
                    color = FridayColors.HudSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.75.dp, FridayColors.HudBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Read aloud to enroll", style = MaterialTheme.typography.labelSmall, color = FridayColors.AccentSoft)
                        Text("\"$nextPrompt\"", style = MaterialTheme.typography.bodySmall, color = FridayColors.TextPrimary)
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    Button(
                        onClick = onEnrollOwnerVoice,
                        enabled = !uiState.isRecordingOwnerVoice,
                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text(if (uiState.isRecordingOwnerVoice) "Listening…" else "Record Sample") }

                    OutlinedButton(
                        onClick = onTestOwnerVoice,
                        enabled = !uiState.isRecordingOwnerVoice && sampleCount > 0,
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Test Voice", color = FridayColors.TextPrimary) }

                    if (sampleCount > 0) {
                        OutlinedButton(onClick = onClearOwnerVoice, shape = RoundedCornerShape(14.dp)) {
                            Text("Wipe", color = FridayColors.Crimson)
                        }
                    }
                }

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
                    Text(uiState.ownerVoiceStatus, style = MaterialTheme.typography.bodySmall, color = FridayColors.AccentSoft)
                }

                val enrolledPitches = uiState.ownerVoiceSamples.map { it.meanPitchHz }.filter { it > 65f }.sorted()
                if (enrolledPitches.isNotEmpty()) {
                    val medianHz = enrolledPitches[enrolledPitches.size / 2].toInt()
                    Text(
                        text = "Enrolled owner timbre profile: ~$medianHz Hz median pitch · $sampleCount/${OwnerVoiceprintStore.MAX_SAMPLES} samples",
                        style = MaterialTheme.typography.labelSmall,
                        color = FridayColors.TextSecondary,
                    )
                }

                uiState.lastVoiceVerification?.let { v ->
                    val badgeColor = if (v.isOwner) FridayColors.Emerald else FridayColors.Crimson
                    val matchPct = (v.similarityScore * 100f).toInt().coerceIn(0, 100)
                    val reqPct = (v.threshold * 100f).toInt().coerceIn(0, 100)
                    Surface(
                        color = badgeColor.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, badgeColor.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (v.isOwner) "✓ Owner Identity Matched" else "✕ Voice Not Recognized",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = badgeColor,
                                )
                                Text(
                                    text = "$matchPct% (need $reqPct%) · ${v.estimatedPitchHz.toInt()} Hz",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(FridayColors.HudSurface),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(v.similarityScore.coerceIn(0.05f, 1f))
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(badgeColor),
                                )
                            }
                        }
                    }
                }

                Text(
                    "Identifies your vocal-tract timbre (MFCC means + pitch F0 + centroid) strictly on-device. Record up to 8 samples in different rooms for highest accuracy.",
                    style = MaterialTheme.typography.labelSmall,
                    color = FridayColors.TextMuted,
                )
            }
        }

        // 3. AI Engine (BYOK)
        item {
            SettingsCard(title = "AI Engine", accent = FridayColors.Accent) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    AiProviderType.entries.forEach { provider ->
                        FilterChip(
                            selected = uiState.settings.providerType == provider,
                            onClick = { onUpdateSettings { it.copy(providerType = provider) } },
                            label = {
                                Text(
                                    when (provider) {
                                        AiProviderType.GEMINI -> "Gemini"
                                        AiProviderType.OPENAI_COMPATIBLE -> "OpenAI / Ollama"
                                        AiProviderType.OFFLINE_ONLY -> "Offline"
                                    },
                                )
                            },
                        )
                    }
                }

                when (uiState.settings.providerType) {
                    AiProviderType.GEMINI -> {
                        Text(
                            text = if (uiState.hasGeminiKey) "Encrypted Gemini key saved" else "Add your Google AI Studio API key",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.hasGeminiKey) FridayColors.Emerald else FridayColors.Amber,
                        )
                        OutlinedTextField(
                            value = geminiKeyDraft,
                            onValueChange = { geminiKeyDraft = it },
                            label = { Text("Gemini API Key") },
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
                                colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                                shape = RoundedCornerShape(14.dp),
                            ) { Text("Save Key") }
                            if (uiState.hasGeminiKey) {
                                OutlinedButton(onClick = { onClearSecret(SecretKeys.GEMINI_API_KEY) }, shape = RoundedCornerShape(14.dp)) {
                                    Text("Remove", color = FridayColors.Crimson)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = uiState.settings.geminiModel,
                            onValueChange = { m -> onUpdateSettings { it.copy(geminiModel = m) } },
                            label = { Text("Model") },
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
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            OpenAiCompatibleReasoningEngine.PROVIDER_PRESETS.forEach { preset ->
                                FilterChip(
                                    selected = uiState.settings.openAiBaseUrl.equals(preset.baseUrl, ignoreCase = true),
                                    onClick = {
                                        onUpdateSettings { it.copy(openAiBaseUrl = preset.baseUrl, openAiModel = preset.defaultModel) }
                                    },
                                    label = { Text(preset.label) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = uiState.settings.openAiBaseUrl,
                            onValueChange = { u -> onUpdateSettings { it.copy(openAiBaseUrl = u) } },
                            label = { Text("Base URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = uiState.settings.openAiModel,
                            onValueChange = { m -> onUpdateSettings { it.copy(openAiModel = m) } },
                            label = { Text("Model ID") },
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
                            label = { Text(if (uiState.hasOpenAiKey) "Replace API Key (saved)" else "API Key (optional for Ollama)") },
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
                                colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                                shape = RoundedCornerShape(14.dp),
                            ) { Text("Save Key") }
                            if (uiState.hasOpenAiKey) {
                                OutlinedButton(onClick = { onClearSecret(SecretKeys.OPENAI_API_KEY) }, shape = RoundedCornerShape(14.dp)) {
                                    Text("Remove", color = FridayColors.Crimson)
                                }
                            }
                        }
                    }

                    AiProviderType.OFFLINE_ONLY -> {
                        Text(
                            "Offline local tools only (timers, alarms, flashlight, memory, notes, calculator, device status).",
                            style = MaterialTheme.typography.bodySmall,
                            color = FridayColors.TextSecondary,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onTestConnection, shape = RoundedCornerShape(14.dp)) {
                        Text("Test Connection", color = FridayColors.Accent)
                    }
                    if (uiState.settings.providerType != AiProviderType.OFFLINE_ONLY) {
                        OutlinedButton(onClick = onFetchModels, shape = RoundedCornerShape(14.dp)) {
                            Text("Fetch Models", color = FridayColors.TextPrimary)
                        }
                    }
                }
                if (uiState.connectionTestStatus.isNotBlank()) {
                    Text(uiState.connectionTestStatus, style = MaterialTheme.typography.bodySmall, color = FridayColors.AccentSoft)
                }
            }
        }

        // 4. Wake Word & Hands-Free
        item {
            SettingsCard(
                title = "Wake Word",
                accent = if (uiState.settings.wakeWordEnabled) FridayColors.Emerald else FridayColors.TextSecondary,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Hands-free \"Hey FRIDAY\" listener", color = FridayColors.TextPrimary)
                        Text(
                            if (uiState.settings.wakeWordEnabled) {
                                "Active while open · supports one-breath commands"
                            } else {
                                "Works out of the box on Android 13+ · ${uiState.wakeWordTemplates.size}/5 optional voice samples"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.settings.wakeWordEnabled) FridayColors.Emerald else FridayColors.TextMuted,
                        )
                    }
                    Switch(checked = uiState.settings.wakeWordEnabled, onCheckedChange = onToggleWakeWord)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onEnrollWakeWord, enabled = !uiState.isEnrollingWakeWord, shape = RoundedCornerShape(14.dp)) {
                        Text(if (uiState.isEnrollingWakeWord) "Recording…" else "Record Sample", color = FridayColors.Accent)
                    }
                    if (uiState.wakeWordTemplates.isNotEmpty()) {
                        OutlinedButton(onClick = onClearWakeWord, shape = RoundedCornerShape(14.dp)) {
                            Text("Clear", color = FridayColors.Crimson)
                        }
                    }
                }
                if (uiState.wakeWordStatus.isNotBlank()) {
                    Text(uiState.wakeWordStatus, style = MaterialTheme.typography.bodySmall, color = FridayColors.AccentSoft)
                }
            }
        }

        // 5. Integrations & Credentials
        item {
            SettingsCard(title = "Integrations & Access", accent = FridayColors.TextSecondary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Notification Context", color = FridayColors.TextPrimary)
                        Text(
                            if (uiState.capabilities.hasNotificationListenerAccess) "Android access granted · OTPs redacted" else "Android Notification Access not granted",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.capabilities.hasNotificationListenerAccess) FridayColors.Emerald else FridayColors.TextMuted,
                        )
                    }
                    Switch(
                        checked = uiState.settings.optInNotifications,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(optInNotifications = v) } },
                    )
                }
                OutlinedButton(onClick = onOpenNotificationAccessSettings, shape = RoundedCornerShape(14.dp)) {
                    Text("Notification Access Settings", color = FridayColors.TextPrimary)
                }

                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Use Current Location for Weather", color = FridayColors.TextPrimary)
                        Text(
                            when {
                                !uiState.settings.optInLocationForWeather -> "Off · Using default city below"
                                uiState.hasLocationPermission -> "Active · Showing weather for your current city"
                                else -> "Location permission not granted · Using default city"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.settings.optInLocationForWeather && uiState.hasLocationPermission) {
                                FridayColors.Emerald
                            } else {
                                FridayColors.TextMuted
                            },
                        )
                    }
                    Switch(
                        checked = uiState.settings.optInLocationForWeather && uiState.hasLocationPermission,
                        onCheckedChange = onToggleLocationWeather,
                    )
                }

                Spacer(Modifier.height(2.dp))
                OutlinedTextField(
                    value = uiState.settings.defaultCity,
                    onValueChange = { c -> onUpdateSettings { it.copy(defaultCity = c) } },
                    label = { Text("Fallback / Default Weather City") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = if (uiState.hasTwitchCreds) {
                        "Twitch: credentials saved · Confidential auto-refresh ready"
                    } else {
                        "Twitch: paste Client ID + Client Secret (click 'New Secret' on dev.twitch.tv)"
                    },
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
                    label = { Text("Twitch Client Secret (auto-refreshed) or OAuth Token") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (twitchClientDraft.isNotBlank() || twitchTokenDraft.isNotBlank()) {
                        Button(
                            onClick = {
                                if (twitchClientDraft.isNotBlank()) onSaveSecret(SecretKeys.TWITCH_CLIENT_ID, twitchClientDraft)
                                if (twitchTokenDraft.isNotBlank()) onSaveSecret(SecretKeys.TWITCH_ACCESS_TOKEN, twitchTokenDraft)
                                twitchClientDraft = ""
                                twitchTokenDraft = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                            shape = RoundedCornerShape(14.dp),
                        ) { Text("Save Twitch") }
                    }
                    if (uiState.hasTwitchCreds) {
                        OutlinedButton(onClick = onTestTwitch, shape = RoundedCornerShape(14.dp)) {
                            Text("Test Twitch", color = FridayColors.AccentSoft)
                        }
                    }
                }
                if (uiState.twitchTestStatus.isNotBlank()) {
                    Text(
                        text = uiState.twitchTestStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.twitchTestStatus.startsWith("OK")) FridayColors.Emerald else FridayColors.Crimson,
                    )
                }

                OutlinedTextField(
                    value = uiState.settings.valorantEndpointUrl,
                    onValueChange = { u -> onUpdateSettings { it.copy(valorantEndpointUrl = u) } },
                    label = { Text("Valorant Endpoint (optional; live VLR.gg default)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = valorantKeyDraft,
                    onValueChange = { valorantKeyDraft = it },
                    label = { Text(if (uiState.hasValorantKey) "Replace Valorant API Key (saved)" else "Valorant API Key (HenrikDev)") },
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
                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.HudElevated, contentColor = FridayColors.Accent),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Save Valorant Key") }
                }
            }
        }

        // 6. Device & Diagnostics
        item {
            val caps = uiState.capabilities
            SettingsCard(title = "Device & Diagnostics", accent = FridayColors.TextSecondary) {
                Text(
                    "${caps.manufacturer} ${caps.model} · Android ${caps.androidRelease} (API ${caps.sdkInt})",
                    style = MaterialTheme.typography.bodySmall,
                    color = FridayColors.TextPrimary,
                )
                CompatRow("Microphone & Speech", caps.hasMicrophone && caps.hasSpeechRecognizer)
                CompatRow("Text-to-Speech", caps.hasTtsEngine)
                CompatRow("Camera & Flash", caps.hasCamera && caps.hasFlashlight)
                CompatRow("Telephony", caps.hasTelephony)
                CompatRow("Single-Use Screen Guard", caps.enforcesSingleUseMediaProjectionToken)

                caps.oemAdvisory()?.let { advisory ->
                    Text(advisory, style = MaterialTheme.typography.labelSmall, color = FridayColors.Amber)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val text = uiState.diagnosticEvents.joinToString("\n") { e ->
                                "[${e.level.name}] ${e.tag}: ${e.message}"
                            }.ifBlank { "No diagnostic events logged yet." }
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("FRIDAY Logs", text))
                            logsCopiedNotice = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = FridayColors.Accent, contentColor = FridayColors.OnAccent),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text(if (logsCopiedNotice) "Copied" else "Copy Logs") }
                    OutlinedButton(onClick = onShareDiagnostics, shape = RoundedCornerShape(14.dp)) {
                        Text("Share", color = FridayColors.TextPrimary)
                    }
                    OutlinedButton(
                        onClick = {
                            logsCopiedNotice = false
                            onClearDiagnostics()
                        },
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("Clear", color = FridayColors.TextMuted) }
                }

                uiState.diagnosticEvents.takeLast(10).reversed().forEach { ev ->
                    Text(
                        text = "${ev.tag}: ${ev.message}",
                        style = MaterialTheme.typography.labelSmall,
                        color = when (ev.level.name) {
                            "ERROR" -> FridayColors.Crimson
                            "WARN" -> FridayColors.Amber
                            else -> FridayColors.TextMuted
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    accent: Color,
    content: @Composable () -> Unit,
) {
    Surface(
        color = FridayColors.HudCard,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(0.75.dp, FridayColors.HudBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = accent)
            content()
        }
    }
}

@Composable
private fun CompatRow(label: String, available: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = FridayColors.TextSecondary)
        Text(
            text = if (available) "Ready" else "Fallback",
            style = MaterialTheme.typography.labelSmall,
            color = if (available) FridayColors.Emerald else FridayColors.Amber,
        )
    }
}
