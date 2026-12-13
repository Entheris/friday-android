package com.friday.assistant

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.friday.assistant.core.brain.BrainTurnResult
import com.friday.assistant.core.brain.PendingConfirmationSession
import com.friday.assistant.core.common.AiProviderType
import com.friday.assistant.core.common.AssistantSettings
import com.friday.assistant.core.common.AssistantState
import com.friday.assistant.core.common.AudioClip
import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.ChatSessionSummary
import com.friday.assistant.core.common.CustomWebhookTool
import com.friday.assistant.core.common.DeviceCapabilities
import com.friday.assistant.core.common.DiagnosticEvent
import com.friday.assistant.core.common.LiveTelemetrySnapshot
import com.friday.assistant.core.common.MemoryFact
import com.friday.assistant.core.common.MessageRole
import com.friday.assistant.core.common.NoteItem
import com.friday.assistant.core.common.RelativeDateResolver
import com.friday.assistant.core.common.VisualFrame
import com.friday.assistant.core.common.VisualSource
import com.friday.assistant.core.memory.SecretKeys
import com.friday.assistant.core.tools.ConfirmationRequest
import com.friday.assistant.core.tools.ToolSpec
import com.friday.assistant.core.voice.NeuralVoicePreset
import com.friday.assistant.core.voice.OwnerVoiceprintSample
import com.friday.assistant.core.voice.OwnerVoiceprintStore
import com.friday.assistant.core.voice.SpeakerVerificationResult
import com.friday.assistant.core.voice.SpeakerVoiceprintExtractor
import com.friday.assistant.core.voice.TtsVoiceOption
import com.friday.assistant.core.voice.WakeWordTemplate
import com.friday.assistant.feature.integrations.GamingCommunitySnapshot
import com.friday.assistant.feature.integrations.ValorantLiveSnapshot
import com.friday.assistant.feature.integrations.WeatherReport
import com.friday.assistant.feature.integrations.WorldMonitorSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import com.friday.assistant.feature.notifications.CapturedNotification
import com.friday.assistant.feature.notifications.NotificationRepository
import com.friday.assistant.feature.vision.FridayProjectionService
import com.friday.assistant.feature.vision.ProjectionStatus
import com.friday.assistant.feature.vision.VisualContextRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class FridayTab {
    HUD,
    WORLD_MONITOR,
    MEMORY,
    TOOLS,
    SETTINGS,
}

data class FridayUiState(
    val selectedTab: FridayTab = FridayTab.HUD,
    val assistantState: AssistantState = AssistantState.IDLE,
    val liveCaption: String = "",
    val statusSubtext: String = "",
    val amplitude: Float = 0f,
    val messages: List<ChatMessage> = emptyList(),
    val activeSessionId: String = ChatMessage.DEFAULT_SESSION_ID,
    val chatSessions: List<ChatSessionSummary> = emptyList(),
    val memoryFacts: List<MemoryFact> = emptyList(),
    val notes: List<NoteItem> = emptyList(),
    val webhooks: List<CustomWebhookTool> = emptyList(),
    val settings: AssistantSettings = AssistantSettings(),
    val capabilities: DeviceCapabilities = DeviceCapabilities.genericFallback(),
    val projectionStatus: ProjectionStatus = ProjectionStatus(),
    val latestVisualFrame: VisualFrame? = null,
    val recentNotifications: List<CapturedNotification> = emptyList(),
    val worldMonitorSnapshot: WorldMonitorSnapshot? = null,
    val gamingSnapshot: GamingCommunitySnapshot? = null,
    val valorantPulseSummary: String? = null,
    val valorantSnapshot: ValorantLiveSnapshot? = null,
    val latestWeather: WeatherReport? = null,
    val telemetry: LiveTelemetrySnapshot = LiveTelemetrySnapshot(),
    val pendingConfirmation: ConfirmationRequest? = null,
    val availableTtsVoices: List<TtsVoiceOption> = emptyList(),
    val wakeWordTemplates: List<WakeWordTemplate> = emptyList(),
    val isEnrollingWakeWord: Boolean = false,
    val isWakeWordListening: Boolean = false,
    val listeningTriggeredByWakeWord: Boolean = false,
    val wakeWordStatus: String = "",
    val ownerVoiceSamples: List<OwnerVoiceprintSample> = emptyList(),
    val isRecordingOwnerVoice: Boolean = false,
    val ownerVoiceStatus: String = "",
    val lastVoiceVerification: SpeakerVerificationResult? = null,
    val diagnosticEvents: List<DiagnosticEvent> = emptyList(),
    val registeredTools: List<ToolSpec> = emptyList(),
    val telemetryDrawerOpen: Boolean = false,
    val connectionTestStatus: String = "",
    val twitchTestStatus: String = "",
    val discoveredModels: List<String> = emptyList(),
    val isRefreshingMonitor: Boolean = false,
    val hasGeminiKey: Boolean = false,
    val hasOpenAiKey: Boolean = false,
    val hasElevenLabsKey: Boolean = false,
    val hasTwitchCreds: Boolean = false,
    val hasValorantKey: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val elevenLabsVoices: List<NeuralVoicePreset> = emptyList(),
    val elevenLabsStatus: String = "",
    val bannerMessage: String? = null,
    val activeVoiceStatus: String = "",
)

class FridayViewModel(application: Application) : AndroidViewModel(application) {
    val container = FridayAppContainer(application)

    private var pendingSession: PendingConfirmationSession? = null
    private var lastTurnLatencyMs: Long = 0L
    private var sessionVerifiedChecksCount: Int = 0
    private var lastMicStartMs: Long = 0L
    private var lastCapabilitiesProbeMs: Long = 0L

    private val _uiState = MutableStateFlow(
        FridayUiState(
            settings = container.settingsFlow.value,
            registeredTools = container.toolRegistry.listSpecs(),
        ),
    )
    val uiState: StateFlow<FridayUiState> = _uiState.asStateFlow()

    init {
        val initialSettings = container.settingsFlow.value
        container.voiceController.initializeTts(
            preferredVoiceName = initialSettings.ttsVoiceName,
            speechRate = initialSettings.ttsSpeechRate,
            pitch = initialSettings.ttsPitch,
        )

        val greeting = container.brain.buildGreeting(initialSettings)
        _uiState.update {
            it.copy(
                liveCaption = greeting,
                statusSubtext = buildProviderStatusTag(initialSettings),
                wakeWordTemplates = container.wakeWordProfileStore.loadTemplates(),
                ownerVoiceSamples = container.ownerVoiceprintStore.loadSamples(),
            )
        }

        refreshCapabilities()
        refreshTelemetry()
        refreshSecretFlags()
        loadPersistedStore()
        observeReactiveStreams()

        // Silently warm live location/city weather + Spotify Top 400 charts in parallel so Home pill & music launch are instant
        if (initialSettings.optInWeather) {
            viewModelScope.launch(Dispatchers.IO) {
                container.refreshWeatherAuto()
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            container.musicChartsClient.warmTopCharts()
        }
    }

    private fun observeReactiveStreams() {
        viewModelScope.launch {
            combine(
                container.voiceController.isListening,
                container.voiceController.isSpeaking,
                container.voiceController.amplitude,
                container.voiceController.partialTranscript,
                container.voiceController.availableVoices,
            ) { listening, speaking, amp, partial, voices ->
                VoiceSnapshot(listening, speaking, amp, partial, voices)
            }.collect { v ->
                val pcmRec = container.voiceUtteranceRecorder.isRecording.value
                _uiState.update { state ->
                    val nextAssistantState = when {
                        state.pendingConfirmation != null -> AssistantState.AWAITING_CONFIRMATION
                        v.listening || pcmRec -> AssistantState.LISTENING
                        state.assistantState == AssistantState.THINKING -> AssistantState.THINKING
                        v.speaking -> AssistantState.SPEAKING
                        else -> state.assistantState.takeIf { it == AssistantState.ERROR } ?: AssistantState.IDLE
                    }
                    state.copy(
                        assistantState = nextAssistantState,
                        amplitude = if (pcmRec) container.voiceUtteranceRecorder.amplitude.value else v.amp,
                        liveCaption = if (v.listening && v.partial.isNotBlank()) v.partial else state.liveCaption,
                        listeningTriggeredByWakeWord = if (nextAssistantState == AssistantState.LISTENING) state.listeningTriggeredByWakeWord else false,
                        availableTtsVoices = v.voices,
                    )
                }
                // Auto-resume foreground "Hey FRIDAY" wake listener cleanly once TTS & voice capture finish
                if (!v.listening && !v.speaking && !pcmRec &&
                    _uiState.value.assistantState == AssistantState.IDLE &&
                    container.settingsFlow.value.wakeWordEnabled &&
                    !container.wakeWordEngine.isRunning
                ) {
                    maybeStartWakeWordListener()
                }
            }
        }

        viewModelScope.launch {
            container.wakeWordEngine.isListeningForWakeWord.collect { armed ->
                _uiState.update { it.copy(isWakeWordListening = armed) }
            }
        }

        viewModelScope.launch {
            combine(
                container.voiceUtteranceRecorder.isRecording,
                container.voiceUtteranceRecorder.amplitude,
            ) { recording, pcmAmp ->
                recording to pcmAmp
            }.collect { (recording, pcmAmp) ->
                _uiState.update { state ->
                    if (recording) {
                        state.copy(
                            assistantState = AssistantState.LISTENING,
                            amplitude = pcmAmp,
                        )
                    } else if (state.assistantState == AssistantState.LISTENING && !container.voiceController.isListening.value) {
                        state.copy(amplitude = 0f)
                    } else {
                        state
                    }
                }
                if (!recording &&
                    !container.voiceController.isListening.value &&
                    !container.voiceController.isSpeaking.value &&
                    _uiState.value.assistantState == AssistantState.IDLE &&
                    container.settingsFlow.value.wakeWordEnabled &&
                    !container.wakeWordEngine.isRunning
                ) {
                    maybeStartWakeWordListener()
                }
            }
        }

        viewModelScope.launch {
            container.voiceController.ttsAvailable.collect {
                refreshCapabilities()
            }
        }

        viewModelScope.launch {
            container.voiceController.activeVoiceStatus.collect { status ->
                _uiState.update { it.copy(activeVoiceStatus = status) }
            }
        }

        viewModelScope.launch {
            VisualContextRepository.projectionStatus.collect { status ->
                _uiState.update { it.copy(projectionStatus = status) }
            }
        }

        viewModelScope.launch {
            VisualContextRepository.latestFrame.collect { frame ->
                _uiState.update { it.copy(latestVisualFrame = frame) }
            }
        }

        viewModelScope.launch {
            NotificationRepository.notifications.collect { list ->
                _uiState.update { it.copy(recentNotifications = list) }
            }
        }

        viewModelScope.launch {
            container.latestWorldMonitor.collect { snap ->
                _uiState.update { it.copy(worldMonitorSnapshot = snap) }
            }
        }

        viewModelScope.launch {
            container.latestWeather.collect { report ->
                _uiState.update { state ->
                    val updatedGreeting = if (state.messages.isEmpty() && state.assistantState == AssistantState.IDLE) {
                        buildTailoredGreeting(state.settings, report, state.notes)
                    } else {
                        state.liveCaption
                    }
                    state.copy(latestWeather = report, liveCaption = updatedGreeting)
                }
            }
        }

        viewModelScope.launch {
            container.latestGamingSnapshot.collect { snap ->
                _uiState.update { it.copy(gamingSnapshot = snap) }
            }
        }

        viewModelScope.launch {
            container.latestValorantPulse.collect { pulse ->
                _uiState.update { it.copy(valorantPulseSummary = pulse) }
            }
        }

        viewModelScope.launch {
            container.latestValorantSnapshot.collect { snap ->
                _uiState.update { it.copy(valorantSnapshot = snap) }
            }
        }

        viewModelScope.launch {
            container.diagnostics.events.collect { events ->
                _uiState.update { it.copy(diagnosticEvents = events) }
            }
        }

        viewModelScope.launch {
            container.settingsFlow.collect { s ->
                _uiState.update {
                    it.copy(
                        settings = s,
                        statusSubtext = buildProviderStatusTag(s),
                    )
                }
            }
        }
    }

    private fun loadPersistedStore() {
        viewModelScope.launch {
            val sessions = container.eventStore.listChatSessions(25)
            val activeId = sessions.firstOrNull()?.id ?: UUID.randomUUID().toString()
            val msgs = if (sessions.isNotEmpty()) {
                container.eventStore.messagesForSession(activeId, 80)
            } else {
                emptyList()
            }
            val facts = container.eventStore.listFacts()
            val notes = container.eventStore.listNotes()
            val hooks = container.eventStore.listWebhooks()
            _uiState.update { state ->
                val updatedGreeting = if (msgs.isEmpty() && state.assistantState == AssistantState.IDLE) {
                    buildTailoredGreeting(state.settings, state.latestWeather, notes)
                } else {
                    state.liveCaption
                }
                state.copy(
                    messages = msgs,
                    activeSessionId = activeId,
                    chatSessions = sessions,
                    memoryFacts = facts,
                    notes = notes,
                    webhooks = hooks,
                    liveCaption = updatedGreeting,
                )
            }
        }
    }

    fun selectTab(tab: FridayTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun toggleTelemetryDrawer() {
        val nextOpen = !_uiState.value.telemetryDrawerOpen
        if (nextOpen) refreshTelemetry()
        _uiState.update { it.copy(telemetryDrawerOpen = nextOpen) }
    }

    fun refreshTelemetry() {
        val snap = container.probeTelemetry(
            lastLatencyMs = lastTurnLatencyMs,
            verifiedChecksSessionCount = sessionVerifiedChecksCount,
        )
        _uiState.update { it.copy(telemetry = snap) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun refreshCapabilities() {
        val caps = container.probeCapabilities()
        lastCapabilitiesProbeMs = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                capabilities = caps,
                hasLocationPermission = container.deviceLocationProvider.hasLocationPermission(),
            )
        }
    }

    fun shouldRequestLocationOnLaunch(): Boolean {
        val s = container.settingsFlow.value
        return s.optInWeather &&
            s.optInLocationForWeather &&
            !s.hasPromptedLocationPermission &&
            !container.deviceLocationProvider.hasLocationPermission()
    }

    fun markLocationPrompted() {
        updateSettings { it.copy(hasPromptedLocationPermission = true) }
    }

    fun onLocationPermissionResult(granted: Boolean) {
        refreshCapabilities()
        if (granted && container.settingsFlow.value.optInWeather) {
            updateSettings { it.copy(optInLocationForWeather = true, hasPromptedLocationPermission = true) }
            viewModelScope.launch(Dispatchers.IO) {
                container.refreshWeatherAuto(forceRefresh = true)
            }
        } else {
            updateSettings { it.copy(hasPromptedLocationPermission = true) }
        }
    }

    fun setLocationWeatherEnabled(enabled: Boolean) {
        updateSettings { it.copy(optInLocationForWeather = enabled) }
        if (container.settingsFlow.value.optInWeather) {
            viewModelScope.launch(Dispatchers.IO) {
                if (enabled && container.deviceLocationProvider.hasLocationPermission()) {
                    container.refreshWeatherAuto(forceRefresh = true)
                } else if (!enabled) {
                    container.refreshWeatherDirect(container.settingsFlow.value.defaultCity, forceRefresh = true)
                }
            }
        }
    }

    fun refreshSecretFlags() {
        _uiState.update {
            it.copy(
                hasGeminiKey = container.secretVault.hasSecret(SecretKeys.GEMINI_API_KEY),
                hasOpenAiKey = container.secretVault.hasSecret(SecretKeys.OPENAI_API_KEY),
                hasElevenLabsKey = container.secretVault.hasSecret(SecretKeys.ELEVENLABS_API_KEY),
                hasTwitchCreds = container.secretVault.hasSecret(SecretKeys.TWITCH_CLIENT_ID) &&
                    container.secretVault.hasSecret(SecretKeys.TWITCH_ACCESS_TOKEN),
                hasValorantKey = container.secretVault.hasSecret(SecretKeys.VALORANT_API_KEY),
                statusSubtext = buildProviderStatusTag(container.settingsFlow.value),
            )
        }
    }

    // --- Core Conversation Turn ---
    fun submitUserPrompt(
        rawText: String,
        audioClip: AudioClip? = null,
        voiceVerificationLabel: String? = null,
    ) {
        val text = rawText.trim()
        if (text.isEmpty() && audioClip == null) return

        container.voiceController.stopSpeaking()
        container.wakeWordEngine.stopListeningLoop()

        val attachedFrame = _uiState.value.latestVisualFrame
        val attachmentLabel = buildList {
            if (!voiceVerificationLabel.isNullOrBlank()) {
                add(voiceVerificationLabel)
            } else {
                audioClip?.let { clip ->
                    val scoreTxt = clip.ownerScore?.let { " · score ${String.format("%.2f", it)}" }.orEmpty()
                    add("Owner-verified voice (${String.format("%.1f", clip.durationMs / 1000.0)}s$scoreTxt)")
                }
            }
            attachedFrame?.let { add("${it.label} (${it.width}x${it.height})") }
        }.joinToString(" + ").ifEmpty { null }

        val displayUserText = if (audioClip != null && text.isEmpty()) {
            "[Owner-verified voice command]"
        } else {
            text
        }

        val sessionId = _uiState.value.activeSessionId.ifBlank { UUID.randomUUID().toString() }
        val userMsg = ChatMessage(
            role = MessageRole.USER,
            content = displayUserText,
            attachmentSummary = attachmentLabel,
            sessionId = sessionId,
        )

        viewModelScope.launch {
            // Instant zero-SQLite-wait UI update + immediate brain launch using in-RAM cached state!
            val currentSessionMsgs = _uiState.value.messages + userMsg
            val sessionTitle = buildSessionTitle(currentSessionMsgs)
            val cachedFacts = _uiState.value.memoryFacts
            val cachedNotes = _uiState.value.notes
            val cachedCaps = if (System.currentTimeMillis() - lastCapabilitiesProbeMs < 60_000L) {
                _uiState.value.capabilities
            } else {
                container.probeCapabilities().also {
                    lastCapabilitiesProbeMs = System.currentTimeMillis()
                }
            }
            val settings = container.settingsFlow.value
            val history = _uiState.value.messages
            val weatherBrief = _uiState.value.latestWeather?.let {
                "${String.format("%.0f", it.temperatureC)}°C, ${it.condition}"
            }

            _uiState.update {
                it.copy(
                    activeSessionId = sessionId,
                    messages = currentSessionMsgs,
                    assistantState = AssistantState.THINKING,
                    listeningTriggeredByWakeWord = false,
                    bannerMessage = null,
                    liveCaption = "Thinking...",
                )
            }

            // Persist user message to encrypted SQLite asynchronously in parallel (never blocks Spotify / AI launch!)
            val persistUserJob = launch(Dispatchers.IO) {
                container.eventStore.appendMessage(userMsg)
                container.eventStore.upsertChatSession(
                    ChatSessionSummary(
                        id = sessionId,
                        title = sessionTitle,
                        updatedAtMs = userMsg.timestampMs,
                        messageCount = currentSessionMsgs.size,
                    ),
                )
                val refreshedSessions = container.eventStore.listChatSessions(25)
                _uiState.update { it.copy(chatSessions = refreshedSessions) }
            }

            val turnStartMs = System.currentTimeMillis()
            val turnResult = container.brain.handleUserTurn(
                userPrompt = if (audioClip != null && text.isEmpty()) {
                    "Listen carefully to the owner's attached voice command, call any appropriate tools, and reply concisely."
                } else {
                    text
                },
                history = history,
                memoryFacts = cachedFacts,
                settings = settings,
                capabilities = cachedCaps,
                activeNotes = cachedNotes,
                cachedWeatherBrief = weatherBrief,
                visualFrame = attachedFrame,
                audioClip = audioClip,
                onStatusUpdate = { status ->
                    _uiState.update { it.copy(liveCaption = status) }
                },
            )
            lastTurnLatencyMs = (System.currentTimeMillis() - turnStartMs).coerceAtLeast(1L)
            if (turnResult is BrainTurnResult.Completed) {
                sessionVerifiedChecksCount += turnResult.assistantMessage.toolTrace.count { it.status == "OK" || it.status == "CONFIRMED_OK" }
            }
            persistUserJob.join()
            handleBrainResult(turnResult)
            refreshTelemetry()
        }
    }

    fun resolveConfirmation(approved: Boolean) {
        val req = _uiState.value.pendingConfirmation ?: return
        val session = pendingSession ?: return
        pendingSession = null
        _uiState.update {
            it.copy(
                pendingConfirmation = null,
                assistantState = AssistantState.THINKING,
                liveCaption = if (approved) "Running ${req.toolName}..." else "Cancelling...",
            )
        }

        viewModelScope.launch {
            val result = container.brain.resolveConfirmation(
                session = session,
                approved = approved,
                confirmationId = req.id,
                history = _uiState.value.messages,
                memoryFacts = container.eventStore.listFacts(),
                settings = container.settingsFlow.value,
                capabilities = container.probeCapabilities(),
                activeNotes = container.eventStore.listNotes(),
                cachedWeatherBrief = _uiState.value.latestWeather?.let {
                    "${String.format("%.0f", it.temperatureC)}°C, ${it.condition}"
                },
                onStatusUpdate = { status -> _uiState.update { it.copy(liveCaption = status) } },
            )
            handleBrainResult(result)
        }
    }

    private suspend fun handleBrainResult(turnResult: BrainTurnResult) {
        when (turnResult) {
            is BrainTurnResult.AwaitingConfirmation -> {
                pendingSession = turnResult.pendingSession
                _uiState.update {
                    it.copy(
                        assistantState = AssistantState.AWAITING_CONFIRMATION,
                        pendingConfirmation = turnResult.confirmationRequest,
                        liveCaption = turnResult.interimMessage,
                    )
                }
                maybeSpeak(turnResult.interimMessage)
            }

            is BrainTurnResult.Completed -> {
                val sessionId = _uiState.value.activeSessionId.ifBlank { ChatMessage.DEFAULT_SESSION_ID }
                val stampedMsg = turnResult.assistantMessage.copy(sessionId = sessionId)
                val allSessionMsgs = _uiState.value.messages + stampedMsg
                val wantsBriefingScreen = turnResult.uiAction == FridayAppContainer.UI_ACTION_OPEN_WORLD_MONITOR &&
                    _uiState.value.messages.lastOrNull { it.role == MessageRole.USER }?.content?.lowercase().orEmpty().let { q ->
                        q.contains("open world monitor") || q.contains("show world monitor") || q.contains("open briefing")
                    }

                // Render reply card IMMEDIATELY without waiting on SQLite persistence!
                _uiState.update {
                    it.copy(
                        assistantState = if (stampedMsg.isError) AssistantState.ERROR else AssistantState.IDLE,
                        messages = allSessionMsgs,
                        liveCaption = stampedMsg.content,
                        selectedTab = if (wantsBriefingScreen) {
                            FridayTab.WORLD_MONITOR
                        } else {
                            it.selectedTab
                        },
                    )
                }

                // Don't talk over freshly launched Spotify / music playback!
                val launchedMusicSuccessfully = stampedMsg.toolTrace.any {
                    it.toolName == com.friday.assistant.core.tools.ToolNames.PLAY_MUSIC && it.status == "OK"
                }
                if (!launchedMusicSuccessfully) {
                    maybeSpeak(stampedMsg.content)
                }

                // Persist reply & refresh facts/notes only when touched (async IO)
                val touchedStore = stampedMsg.toolTrace.any {
                    it.toolName in setOf(
                        com.friday.assistant.core.tools.ToolNames.SAVE_MEMORY,
                        com.friday.assistant.core.tools.ToolNames.FORGET_MEMORY,
                        com.friday.assistant.core.tools.ToolNames.WIPE_MEMORY,
                        com.friday.assistant.core.tools.ToolNames.ADD_NOTE,
                    )
                }
                viewModelScope.launch(Dispatchers.IO) {
                    container.eventStore.appendMessage(stampedMsg)
                    container.eventStore.upsertChatSession(
                        ChatSessionSummary(
                            id = sessionId,
                            title = buildSessionTitle(allSessionMsgs),
                            updatedAtMs = stampedMsg.timestampMs,
                            messageCount = allSessionMsgs.size,
                        ),
                    )
                    val updatedSessions = container.eventStore.listChatSessions(25)
                    val updatedFacts = if (touchedStore) container.eventStore.listFacts() else _uiState.value.memoryFacts
                    val updatedNotes = if (touchedStore) container.eventStore.listNotes() else _uiState.value.notes
                    _uiState.update {
                        it.copy(
                            chatSessions = updatedSessions,
                            memoryFacts = updatedFacts,
                            notes = updatedNotes,
                        )
                    }
                }
            }
        }
    }

    private fun maybeSpeak(text: String) {
        val s = container.settingsFlow.value
        if (s.voiceEnabled && s.autoSpeakReplies) {
            container.wakeWordEngine.stopListeningLoop()
            container.voiceController.speak(
                rawText = text,
                mode = s.voiceEngineMode,
                geminiVoice = s.neuralVoiceName,
                openAiVoice = s.openAiVoiceName,
                elevenLabsVoiceId = s.elevenLabsVoiceId,
                elevenLabsVoiceName = s.elevenLabsVoiceName,
                elevenLabsModelId = s.elevenLabsModelId,
            )
        } else if (s.wakeWordEnabled && _uiState.value.assistantState == AssistantState.IDLE && !container.wakeWordEngine.isRunning) {
            maybeStartWakeWordListener()
        }
    }

    fun startFreshConversation() {
        container.voiceController.stopSpeaking()
        container.wakeWordEngine.stopListeningLoop()
        viewModelScope.launch {
            val sessions = container.eventStore.listChatSessions(25)
            val newSessionId = UUID.randomUUID().toString()
            _uiState.update { state ->
                state.copy(
                    activeSessionId = newSessionId,
                    messages = emptyList(),
                    chatSessions = sessions,
                    assistantState = AssistantState.IDLE,
                    liveCaption = buildTailoredGreeting(container.settingsFlow.value, state.latestWeather, state.notes),
                )
            }
        }
    }

    fun selectChatSession(sessionId: String) {
        if (sessionId == _uiState.value.activeSessionId && _uiState.value.messages.isNotEmpty()) return
        container.voiceController.stopSpeaking()
        container.wakeWordEngine.stopListeningLoop()
        viewModelScope.launch {
            val msgs = container.eventStore.messagesForSession(sessionId, 80)
            val sessions = container.eventStore.listChatSessions(25)
            _uiState.update { state ->
                state.copy(
                    activeSessionId = sessionId,
                    messages = msgs,
                    chatSessions = sessions,
                    assistantState = AssistantState.IDLE,
                    liveCaption = msgs.lastOrNull { it.role == MessageRole.ASSISTANT }?.content
                        ?: buildTailoredGreeting(container.settingsFlow.value, state.latestWeather, state.notes),
                )
            }
        }
    }

    fun deleteChatSession(sessionId: String) {
        viewModelScope.launch {
            container.eventStore.deleteChatSession(sessionId)
            val remaining = container.eventStore.listChatSessions(25)
            val deletingActive = sessionId == _uiState.value.activeSessionId
            _uiState.update { state ->
                if (deletingActive) {
                    state.copy(
                        activeSessionId = UUID.randomUUID().toString(),
                        messages = emptyList(),
                        chatSessions = remaining,
                        assistantState = AssistantState.IDLE,
                        liveCaption = buildTailoredGreeting(container.settingsFlow.value, state.latestWeather, state.notes),
                    )
                } else {
                    state.copy(chatSessions = remaining)
                }
            }
        }
    }

    fun pauseTransientVoiceCapture() {
        container.wakeWordEngine.stopListeningLoop()
        if (container.voiceController.isListening.value) {
            container.voiceController.stopListening()
        }
        if (container.voiceUtteranceRecorder.isRecording.value) {
            container.voiceUtteranceRecorder.cancel()
        }
    }

    fun resumeWakeWordIfEnabled(hasAudioPermission: Boolean) {
        if (!hasAudioPermission) return
        if (!container.settingsFlow.value.wakeWordEnabled) return
        if (_uiState.value.assistantState != AssistantState.IDLE) return
        if (container.voiceController.isSpeaking.value || container.voiceController.isListening.value || container.voiceUtteranceRecorder.isRecording.value) {
            return
        }
        if (!container.wakeWordEngine.isRunning) {
            maybeStartWakeWordListener()
        }
    }

    private fun buildSessionTitle(msgs: List<ChatMessage>): String {
        val firstUser = msgs.firstOrNull { it.role == MessageRole.USER }?.content?.trim().orEmpty()
        val clean = firstUser.replace(Regex("\\s+"), " ").trim()
        return when {
            clean.isEmpty() -> "Conversation"
            clean.length <= 46 -> clean
            else -> clean.take(45).trimEnd() + "…"
        }
    }

    private fun buildTailoredGreeting(
        settings: AssistantSettings,
        weather: WeatherReport?,
        notes: List<NoteItem>,
    ): String {
        val weatherTag = weather?.let {
            "${String.format("%.0f", it.temperatureC)}° and ${it.condition.lowercase()}"
        }
        val openCount = notes.count { !it.isDone }
        return container.brain.buildGreeting(
            settings = settings,
            weatherBrief = weatherTag,
            openNotesCount = openCount,
            weatherCity = weather?.locationLabel,
        )
    }

    // --- Voice, Owner Voice Lock & Wake Word ---
    fun onVisualizerTapped(hasAudioPermission: Boolean, requestAudioPermission: () -> Unit) {
        if (container.voiceController.isSpeaking.value) {
            container.voiceController.stopSpeaking()
        container.wakeWordEngine.stopListeningLoop()
            return
        }
        val now = System.currentTimeMillis()
        if (container.voiceUtteranceRecorder.isRecording.value) {
            // Debounce accidental double-tap within 420ms of starting voice capture!
            if (now - lastMicStartMs < 420L) return
            container.voiceUtteranceRecorder.stopEarly()
            return
        }
        if (container.voiceController.isListening.value) {
            if (now - lastMicStartMs < 420L) return
            container.voiceController.stopListening()
            return
        }
        if (!hasAudioPermission) {
            requestAudioPermission()
            return
        }
        lastMicStartMs = now
        startVoiceCapture()
    }

    fun startVoiceCapture(fromWakeWord: Boolean = false) {
        // Release wake-word mic cleanly before opening active command recording
        container.wakeWordEngine.stopListeningLoop()
        val settings = container.settingsFlow.value
        val nick = settings.userNickname.ifBlank { "boss" }
        val listeningPrompt = if (fromWakeWord) {
            "Heard \"Hey FRIDAY\" — I'm listening, $nick…"
        } else {
            "Listening — speak now…"
        }

        if (!settings.ownerVoiceLockEnabled) {
            _uiState.update {
                it.copy(
                    selectedTab = FridayTab.HUD,
                    assistantState = AssistantState.LISTENING,
                    listeningTriggeredByWakeWord = fromWakeWord,
                    bannerMessage = null,
                    liveCaption = listeningPrompt,
                )
            }
            viewModelScope.launch {
                container.voiceController.playListeningCue(isWakeChime = fromWakeWord)
                startStandardSpeechRecognition()
            }
            return
        }

        val enrolled = container.ownerVoiceprintStore.loadSamples()
        if (enrolled.isEmpty()) {
            _uiState.update {
                it.copy(
                    assistantState = AssistantState.ERROR,
                    bannerMessage = "Owner Voice Lock is ON, but no voiceprint is enrolled yet. Enroll 3 samples in Settings -> Owner Voice Lock.",
                    liveCaption = "Enroll your voiceprint in Settings first.",
                )
            }
            return
        }

        val useGeminiDirectAudio = settings.providerType == AiProviderType.GEMINI &&
            container.secretVault.hasSecret(SecretKeys.GEMINI_API_KEY)

        if (useGeminiDirectAudio) {
            // Single-pass verified capture: chime -> adaptive VAD -> verify owner locally -> sub-second local PCM ASR
            _uiState.update {
                it.copy(
                    selectedTab = FridayTab.HUD,
                    assistantState = AssistantState.LISTENING,
                    listeningTriggeredByWakeWord = fromWakeWord,
                    bannerMessage = null,
                    liveCaption = listeningPrompt,
                )
            }
            viewModelScope.launch {
                container.voiceController.playListeningCue(isWakeChime = fromWakeWord)
                container.voiceUtteranceRecorder.recordSpokenCommand(
                    maxDurationMs = 20_000L,
                    silenceHoldMs = 2200L,
                    skipTapBlanking = fromWakeWord,
                    noSpeechTimeoutMs = if (fromWakeWord) 6500L else 5500L,
                ) { result ->
                    result.fold(
                        onSuccess = { pcm ->
                            val verification = SpeakerVoiceprintExtractor.verify(
                                pcmSamples = pcm,
                                enrolledSamples = enrolled,
                                threshold = settings.voiceLockStrictness.threshold,
                            )
                            _uiState.update { it.copy(lastVoiceVerification = verification) }
                            if (!verification.isOwner) {
                                container.diagnostics.warn("OwnerVoiceLock", "Rejected voice command: ${verification.reason}")
                                _uiState.update {
                                    it.copy(
                                        assistantState = AssistantState.ERROR,
                                        listeningTriggeredByWakeWord = false,
                                        liveCaption = "Voice not recognized as owner. Ignored.",
                                        bannerMessage = verification.reason,
                                    )
                                }
                                scheduleWakeWordRecoveryAfterError()
                            } else {
                                container.diagnostics.info("OwnerVoiceLock", "Verified owner voice: ${verification.reason}")
                                val matchPct = (verification.similarityScore * 100f).toInt().coerceIn(0, 100)
                                val pitchTag = if (verification.estimatedPitchHz > 65f) " · ${verification.estimatedPitchHz.toInt()} Hz" else ""
                                val rawDurMs = (pcm.size * 1000L) / SpeakerVoiceprintExtractor.SAMPLE_RATE_HZ
                                val badge = "✓ Owner verified · $matchPct%$pitchTag (${String.format("%.1f", rawDurMs / 1000.0)}s)"
                                _uiState.update {
                                    it.copy(
                                        assistantState = AssistantState.THINKING,
                                        listeningTriggeredByWakeWord = false,
                                        liveCaption = "Owner verified ($matchPct%$pitchTag) — transcribing…",
                                    )
                                }
                                viewModelScope.launch {
                                    val trimmed16k = SpeakerVoiceprintExtractor.trimSilence16k(pcm, maxSeconds = 19)

                                    // FAST PATH (Android 13+ / API 33+): Transcribe the exact owner-verified PCM locally
                                    // via Android SpeechRecognizer EXTRA_AUDIO_SOURCE (~300-600ms, ZERO cloud audio timeout!)
                                    val localAsr = container.voiceController.transcribePcmLocally(trimmed16k, timeoutMs = 4500L)
                                    val localTranscript = localAsr.getOrNull()?.trim().orEmpty()
                                    if (localTranscript.isNotBlank()) {
                                        container.diagnostics.info("OwnerVoiceLock", "Local fast ASR transcript: \"$localTranscript\"")
                                        submitUserPrompt(
                                            rawText = localTranscript,
                                            audioClip = null,
                                            voiceVerificationLabel = badge,
                                        )
                                        return@launch
                                    }

                                    // Fallback (Android 8-12 or if device ASR doesn't support EXTRA_AUDIO_SOURCE):
                                    // Compact 8kHz trimmed WAV -> fast 12s-bounded Gemini Flash ASR
                                    val (compactPcm, asrSampleRate) = SpeakerVoiceprintExtractor.trimAndDownsampleForAsr(trimmed16k)
                                    val compactWav = SpeakerVoiceprintExtractor.encodePcmToWav(compactPcm, asrSampleRate)
                                    container.diagnostics.info(
                                        "OwnerVoiceLock",
                                        "Local ASR unavailable (${localAsr.exceptionOrNull()?.message ?: "empty"}); trying fast cloud ASR (${compactWav.size / 1024} KB @ ${asrSampleRate}Hz)",
                                    )
                                    val asrResult = container.geminiEngine.transcribeAudio(compactWav)
                                    asrResult.fold(
                                        onSuccess = { transcript ->
                                            if (transcript.isNotBlank()) {
                                                container.diagnostics.info("OwnerVoiceLock", "Cloud ASR transcript: \"$transcript\"")
                                                submitUserPrompt(
                                                    rawText = transcript,
                                                    audioClip = null,
                                                    voiceVerificationLabel = badge,
                                                )
                                            } else {
                                                container.diagnostics.warn("OwnerVoiceLock", "Verified owner audio contained no intelligible words.")
                                                _uiState.update {
                                                    it.copy(
                                                        assistantState = AssistantState.IDLE,
                                                        liveCaption = "Owner verified, but didn't catch clear words. Say \"Hey FRIDAY\" or tap mic.",
                                                        bannerMessage = "No clear speech was detected after voice verification. Try speaking slightly closer to the mic.",
                                                    )
                                                }
                                                maybeStartWakeWordListener()
                                            }
                                        },
                                        onFailure = { asrErr ->
                                            container.diagnostics.warn(
                                                "OwnerVoiceLock",
                                                "Cloud ASR timed out/failed (${asrErr.message}); switching to instant live SpeechRecognizer.",
                                            )
                                            _uiState.update {
                                                it.copy(
                                                    assistantState = AssistantState.IDLE,
                                                    liveCaption = "Owner verified — voice upload stalled. Tap mic to speak again.",
                                                    bannerMessage = "Owner voice verified ($matchPct%), but audio transcription timed out. Tap mic to speak again.",
                                                )
                                            }
                                            maybeStartWakeWordListener()
                                        },
                                    )
                                }
                            }
                        },
                        onFailure = { err ->
                            _uiState.update {
                                it.copy(
                                    assistantState = AssistantState.IDLE,
                                    listeningTriggeredByWakeWord = false,
                                    bannerMessage = err.message ?: "Voice recording failed.",
                                )
                            }
                            maybeStartWakeWordListener()
                        },
                    )
                }
            }
        } else {
            // Universal offline / OpenAI-compatible path: 2.2s local speaker check -> unlock SpeechRecognizer ONLY if verified owner
            _uiState.update {
                it.copy(
                    selectedTab = FridayTab.HUD,
                    assistantState = AssistantState.LISTENING,
                    listeningTriggeredByWakeWord = fromWakeWord,
                    liveCaption = "Owner Voice Check — speak to unlock voice...",
                )
            }
            viewModelScope.launch {
                container.voiceController.playListeningCue(isWakeChime = fromWakeWord)
                container.voiceUtteranceRecorder.recordFixedWindow(durationMs = 2200L) { result ->
                    result.fold(
                        onSuccess = { pcm ->
                            val verification = SpeakerVoiceprintExtractor.verify(
                                pcmSamples = pcm,
                                enrolledSamples = enrolled,
                                threshold = settings.voiceLockStrictness.threshold,
                            )
                            _uiState.update { it.copy(lastVoiceVerification = verification) }
                            if (!verification.isOwner) {
                                container.diagnostics.warn("OwnerVoiceLock", "Rejected unlock check: ${verification.reason}")
                                _uiState.update {
                                    it.copy(
                                        assistantState = AssistantState.ERROR,
                                        listeningTriggeredByWakeWord = false,
                                        liveCaption = "Voice not recognized as owner. Ignored.",
                                        bannerMessage = verification.reason,
                                    )
                                }
                                scheduleWakeWordRecoveryAfterError()
                            } else {
                                container.diagnostics.info("OwnerVoiceLock", "Owner unlocked voice command (${verification.reason})")
                                _uiState.update {
                                    it.copy(liveCaption = "Owner verified (${String.format("%.2f", verification.similarityScore)}) — speak your command...")
                                }
                                startStandardSpeechRecognition()
                            }
                        },
                        onFailure = { err ->
                            _uiState.update {
                                it.copy(
                                    assistantState = AssistantState.IDLE,
                                    listeningTriggeredByWakeWord = false,
                                    bannerMessage = err.message ?: "Voice verification capture failed.",
                                )
                            }
                            maybeStartWakeWordListener()
                        },
                    )
                }
            }
        }
    }

    private fun scheduleWakeWordRecoveryAfterError() {
        if (!container.settingsFlow.value.wakeWordEnabled) return
        viewModelScope.launch {
            delay(2800L)
            if (_uiState.value.assistantState == AssistantState.ERROR &&
                !container.voiceController.isListening.value &&
                !container.voiceUtteranceRecorder.isRecording.value
            ) {
                _uiState.update { it.copy(assistantState = AssistantState.IDLE) }
                maybeStartWakeWordListener()
            }
        }
    }

    private fun startStandardSpeechRecognition() {
        container.voiceController.startListening(
            onFinalTranscript = { transcript ->
                submitUserPrompt(transcript)
            },
            onError = { errMsg ->
                _uiState.update {
                    it.copy(
                        assistantState = AssistantState.IDLE,
                        listeningTriggeredByWakeWord = false,
                        bannerMessage = errMsg,
                    )
                }
                maybeStartWakeWordListener()
            },
        )
    }

    fun enrollOwnerVoiceSample() {
        val currentSamples = container.ownerVoiceprintStore.loadSamples()
        val promptIdx = currentSamples.size % OwnerVoiceprintStore.ENROLLMENT_PROMPTS.size
        val prompt = OwnerVoiceprintStore.ENROLLMENT_PROMPTS[promptIdx]
        _uiState.update {
            it.copy(
                isRecordingOwnerVoice = true,
                ownerVoiceStatus = "Recording 2.8s — read clearly: \"$prompt\"",
            )
        }
        container.voiceUtteranceRecorder.recordFixedWindow(durationMs = 2800L) { res ->
            res.fold(
                onSuccess = { pcm ->
                    val extracted = SpeakerVoiceprintExtractor.extract(pcm)
                    if (extracted == null) {
                        _uiState.update {
                            it.copy(
                                isRecordingOwnerVoice = false,
                                ownerVoiceStatus = "Sample was too quiet or short. Speak clearly at normal volume near the phone.",
                            )
                        }
                        return@fold
                    }
                    val sample = OwnerVoiceprintSample(
                        id = "ovp-${System.currentTimeMillis()}",
                        promptLabel = prompt,
                        embedding = extracted.embedding,
                        meanPitchHz = extracted.meanPitchHz,
                        voicedFrameCount = extracted.voicedFrames,
                    )
                    val updated = container.ownerVoiceprintStore.addSample(sample)
                    if (updated.size >= 3 && !container.settingsFlow.value.ownerVoiceLockEnabled) {
                        updateSettings { it.copy(ownerVoiceLockEnabled = true) }
                    }
                    container.diagnostics.info(
                        "OwnerVoiceLock",
                        "Enrolled sample #${updated.size} (voicedFrames=${extracted.voicedFrames}, pitch=${String.format("%.0f", extracted.meanPitchHz)}Hz)",
                    )
                    _uiState.update {
                        it.copy(
                            isRecordingOwnerVoice = false,
                            ownerVoiceSamples = updated,
                            ownerVoiceStatus = "Enrolled sample #${updated.size}/${OwnerVoiceprintStore.MAX_SAMPLES} " +
                                "(est. pitch ${String.format("%.0f", extracted.meanPitchHz)} Hz, ${extracted.voicedFrames} voiced frames). " +
                                if (updated.size >= 3) "Owner Voice Lock ready!" else "Record ${3 - updated.size} more sample(s) for best accuracy.",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isRecordingOwnerVoice = false,
                            ownerVoiceStatus = err.message ?: "Voiceprint recording failed.",
                        )
                    }
                },
            )
        }
    }

    fun testOwnerVoiceLive() {
        val samples = container.ownerVoiceprintStore.loadSamples()
        if (samples.isEmpty()) {
            _uiState.update { it.copy(ownerVoiceStatus = "Enroll at least 1 voice sample first (3 recommended).") }
            return
        }
        val threshold = container.settingsFlow.value.voiceLockStrictness.threshold
        _uiState.update {
            it.copy(
                isRecordingOwnerVoice = true,
                ownerVoiceStatus = "Recording 2.4s live test — speak now (try your own voice, then test someone else!)...",
            )
        }
        container.voiceUtteranceRecorder.recordFixedWindow(durationMs = 2400L) { res ->
            res.fold(
                onSuccess = { pcm ->
                    val verification = SpeakerVoiceprintExtractor.verify(pcm, samples, threshold)
                    _uiState.update {
                        it.copy(
                            isRecordingOwnerVoice = false,
                            lastVoiceVerification = verification,
                            ownerVoiceStatus = "${if (verification.isOwner) "PASS" else "REJECTED"}: ${verification.reason} " +
                                "(pitch ${String.format("%.0f", verification.estimatedPitchHz)} Hz)",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isRecordingOwnerVoice = false,
                            ownerVoiceStatus = err.message ?: "Live voice test failed.",
                        )
                    }
                },
            )
        }
    }

    fun clearOwnerVoiceprint() {
        container.ownerVoiceprintStore.clearAll()
        updateSettings { it.copy(ownerVoiceLockEnabled = false) }
        _uiState.update {
            it.copy(
                ownerVoiceSamples = emptyList(),
                lastVoiceVerification = null,
                ownerVoiceStatus = "Encrypted owner voiceprint wiped and Owner Voice Lock disabled.",
            )
        }
    }

    fun enrollWakeWordSample() {
        val phrase = container.settingsFlow.value.wakeWordPhrase.ifBlank { "hey friday" }
        _uiState.update { it.copy(isEnrollingWakeWord = true, wakeWordStatus = "Recording 1.6s sample — say \"$phrase\" now...") }
        container.wakeWordEngine.recordEnrollmentSample(phrase) { res ->
            res.fold(
                onSuccess = {
                    val all = container.wakeWordProfileStore.loadTemplates()
                    _uiState.update {
                        it.copy(
                            isEnrollingWakeWord = false,
                            wakeWordTemplates = all,
                            wakeWordStatus = "Enrolled sample #${all.size} for \"$phrase\" (stored locally only).",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isEnrollingWakeWord = false,
                            wakeWordStatus = err.message ?: "Wake-word recording failed.",
                        )
                    }
                },
            )
        }
    }

    fun clearWakeWordSamples() {
        container.wakeWordEngine.stopListeningLoop()
        container.wakeWordProfileStore.clearTemplates()
        updateSettings { it.copy(wakeWordEnabled = false) }
        _uiState.update { it.copy(wakeWordTemplates = emptyList(), wakeWordStatus = "Wake-word templates cleared.") }
    }

    fun setWakeWordActive(enabled: Boolean) {
        updateSettings { it.copy(wakeWordEnabled = enabled) }
        if (enabled) {
            maybeStartWakeWordListener()
            _uiState.update {
                it.copy(
                    wakeWordStatus = if (container.settingsFlow.value.ownerVoiceLockEnabled) {
                        "Active — say \"Hey FRIDAY\" (Owner Voice Lock protected)."
                    } else {
                        "Active — say \"Hey FRIDAY\" anytime while FRIDAY is open."
                    },
                )
            }
        } else {
            container.wakeWordEngine.stopListeningLoop()
            _uiState.update { it.copy(wakeWordStatus = "Wake-word detector paused.") }
        }
    }

    private fun maybeStartWakeWordListener() {
        if (!container.settingsFlow.value.wakeWordEnabled) return
        val caps = container.probeCapabilities()
        if (!caps.hasRecordAudioPermission) return
        val phrase = container.settingsFlow.value.wakeWordPhrase.ifBlank { "hey friday" }
        val useStreamingOnDevice = container.voiceController.isOnDeviceRecognitionAvailable
        val useLocalPhraseAsr = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        container.wakeWordEngine.startListeningLoop(
            wakePhrase = phrase,
            ownerSamplesProvider = { container.ownerVoiceprintStore.loadSamples() },
            requireOwnerVoice = { container.settingsFlow.value.ownerVoiceLockEnabled },
            ownerThresholdProvider = { container.settingsFlow.value.voiceLockStrictness.threshold },
            streamingWakeSessionFactory = if (useStreamingOnDevice) {
                { onHyps, onClosed -> container.voiceController.openStreamingWakeSession(onHyps, onClosed) }
            } else {
                null
            },
            phraseHypothesesTranscriber = if (useLocalPhraseAsr) {
                { pcm ->
                    container.voiceController.transcribePcmHypotheses(
                        pcm16k = pcm,
                        timeoutMs = 2200L,
                        allowSystemFallback = false,
                    ).getOrDefault(emptyList())
                }
            } else {
                null
            },
            onWakeTrace = { msg -> container.diagnostics.info("WakeWord", msg) },
            onSpeakerRejected = { rejection ->
                container.diagnostics.warn("WakeWord", "Ignored non-owner wake word: ${rejection.reason}")
                _uiState.update { it.copy(lastVoiceVerification = rejection) }
            },
            onWakeWordDetected = { score, trailingCommand ->
                // Note: WakeWordEngine has ALREADY stopped & released AudioRecord cleanly before invoking this!
                container.diagnostics.info(
                    "WakeWord",
                    "Wake-word matched (score=${String.format("%.2f", score)}, oneBreathCmd='${trailingCommand.take(40)}')",
                )
                if (trailingCommand.isNotBlank()) {
                    _uiState.update { it.copy(selectedTab = FridayTab.HUD) }
                    viewModelScope.launch {
                        container.voiceController.playListeningCue(isWakeChime = true)
                    }
                    submitUserPrompt(
                        rawText = trailingCommand,
                        audioClip = null,
                        voiceVerificationLabel = "Wake word · Hey FRIDAY",
                    )
                } else {
                    lastMicStartMs = System.currentTimeMillis()
                    startVoiceCapture(fromWakeWord = true)
                }
            },
            onError = { err ->
                container.diagnostics.warn("WakeWord", err)
                updateSettings { it.copy(wakeWordEnabled = false) }
                _uiState.update { it.copy(wakeWordStatus = err, bannerMessage = err) }
            },
        )
    }

    // --- Vision (Screen Share & Camera) ---
    fun onMediaProjectionConsentResult(resultCode: Int, data: Intent?) {
        val ctx = getApplication<Application>()
        if (data == null) {
            VisualContextRepository.stateMachine.onConsentDenied()
            _uiState.update { it.copy(bannerMessage = "Screen sharing was cancelled.") }
            return
        }
        val startIntent = FridayProjectionService.buildStartIntent(ctx, resultCode, data)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(ctx, startIntent)
        } else {
            ctx.startService(startIntent)
        }
    }

    fun stopScreenSharing() {
        val ctx = getApplication<Application>()
        ctx.startService(FridayProjectionService.buildStopIntent(ctx))
    }

    fun attachCameraBitmap(bitmap: Bitmap) {
        VisualContextRepository.updateFromBitmap(bitmap, VisualSource.CAMERA, label = "Camera Snapshot")
        _uiState.update { it.copy(bannerMessage = "Camera snapshot attached (in RAM only). Ask FRIDAY what you want analyzed.") }
    }

    fun clearVisualFrame() {
        VisualContextRepository.clearFrame()
    }

    fun updateWeatherCityAndRefresh(city: String) {
        val clean = city.trim()
        if (clean.isEmpty()) return
        updateSettings { it.copy(defaultCity = clean) }
        if (container.settingsFlow.value.optInWeather) {
            viewModelScope.launch {
                _uiState.update { it.copy(isRefreshingMonitor = true) }
                val res = container.refreshWeatherDirect(clean)
                res.onFailure { err ->
                    _uiState.update { it.copy(bannerMessage = "Weather lookup for '$clean' failed: ${err.message}") }
                }
                _uiState.update { it.copy(isRefreshingMonitor = false) }
            }
        }
    }

    // --- World Monitor, Gaming Community & Weather ---
    fun refreshWorldMonitor() {
        val s = container.settingsFlow.value
        if (!s.optInWorldMonitor && !s.optInWeather && !s.optInGamingCommunity) {
            _uiState.update {
                it.copy(bannerMessage = "Enable Weather, News, or Gaming opt-in switches first to fetch live feeds.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingMonitor = true) }
            coroutineScope {
                val newsJob = if (s.optInWorldMonitor) async { container.refreshWorldMonitorDirect() } else null
                val weatherJob = if (s.optInWeather) async { container.refreshWeatherAuto(forceRefresh = true) } else null
                val gamingJob = if (s.optInGamingCommunity) async { container.refreshGamingCommunityDirect(forceRefresh = true) } else null
                val valJob = if (s.optInValorant) async { container.refreshValorantPulseDirect(forceRefresh = true) } else null
                newsJob?.await()
                weatherJob?.await()
                gamingJob?.await()
                valJob?.await()
            }
            _uiState.update { it.copy(isRefreshingMonitor = false) }
        }
    }

    // --- Memory & Notes & Webhooks ---
    fun addManualMemoryFact(key: String, value: String, category: String) {
        if (key.isBlank() || value.isBlank()) return
        viewModelScope.launch {
            container.eventStore.upsertFact(MemoryFact(key = key.trim(), value = value.trim(), category = category.ifBlank { "general" }))
            _uiState.update { it.copy(memoryFacts = container.eventStore.listFacts()) }
        }
    }

    fun deleteMemoryFact(id: String) {
        viewModelScope.launch {
            container.eventStore.deleteFact(id)
            _uiState.update { it.copy(memoryFacts = container.eventStore.listFacts()) }
        }
    }

    fun addNote(title: String, body: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val cleanTitle = title.trim()
            val cleanBody = body.trim()
            val resolved = RelativeDateResolver.resolve("$cleanTitle $cleanBody")
            container.eventStore.upsertNote(
                NoteItem(
                    title = cleanTitle,
                    body = cleanBody,
                    dueDateIso = resolved?.isoDate.orEmpty(),
                    dueDateLabel = resolved?.fullLabel().orEmpty(),
                ),
            )
            _uiState.update { it.copy(notes = container.eventStore.listNotes()) }
        }
    }

    fun toggleNoteDone(id: String) {
        viewModelScope.launch {
            container.eventStore.toggleNoteDone(id)
            _uiState.update { it.copy(notes = container.eventStore.listNotes()) }
        }
    }

    fun deleteNote(id: String) {
        viewModelScope.launch {
            container.eventStore.deleteNote(id)
            _uiState.update { it.copy(notes = container.eventStore.listNotes()) }
        }
    }

    fun wipeAllMemoryNow() {
        viewModelScope.launch {
            container.eventStore.wipeAllData()
            _uiState.update {
                it.copy(
                    activeSessionId = UUID.randomUUID().toString(),
                    messages = emptyList(),
                    chatSessions = emptyList(),
                    memoryFacts = emptyList(),
                    notes = emptyList(),
                    webhooks = emptyList(),
                    bannerMessage = "All local conversations, memory facts, notes, and webhooks were permanently erased.",
                )
            }
        }
    }

    suspend fun exportMemoryJson(): String = container.eventStore.exportNonSecretJson()

    fun saveWebhook(webhook: CustomWebhookTool) {
        viewModelScope.launch {
            container.eventStore.upsertWebhook(webhook)
            _uiState.update { it.copy(webhooks = container.eventStore.listWebhooks()) }
        }
    }

    fun deleteWebhook(id: String) {
        viewModelScope.launch {
            container.eventStore.deleteWebhook(id)
            _uiState.update { it.copy(webhooks = container.eventStore.listWebhooks()) }
        }
    }

    // --- Settings, Encrypted Keys & Diagnostics ---
    fun updateSettings(transform: (AssistantSettings) -> AssistantSettings) {
        val updated = transform(container.settingsFlow.value)
        container.updateSettings(updated)
    }

    fun saveSecret(secretKey: String, value: String) {
        container.secretVault.putSecret(secretKey, value)
        refreshSecretFlags()
        // Auto-discover active compatible models when an AI API key is saved
        if (secretKey == SecretKeys.GEMINI_API_KEY || secretKey == SecretKeys.OPENAI_API_KEY) {
            fetchAvailableModels()
        }
        if (secretKey == SecretKeys.ELEVENLABS_API_KEY) {
            updateSettings { it.copy(voiceEngineMode = com.friday.assistant.core.common.VoiceEngineMode.ELEVENLABS_NEURAL) }
            fetchElevenLabsVoices()
        }
        if (secretKey == SecretKeys.TWITCH_CLIENT_ID || secretKey == SecretKeys.TWITCH_ACCESS_TOKEN) {
            val hasBoth = container.secretVault.hasSecret(SecretKeys.TWITCH_CLIENT_ID) &&
                container.secretVault.hasSecret(SecretKeys.TWITCH_ACCESS_TOKEN)
            if (hasBoth) {
                updateSettings { it.copy(optInTwitch = true) }
                testTwitchConnection()
            }
        }
    }

    fun testTwitchConnection() {
        viewModelScope.launch {
            _uiState.update { it.copy(twitchTestStatus = "Testing Twitch Helix connection…") }
            val result = container.twitchClient.testConnection()
            _uiState.update {
                it.copy(
                    twitchTestStatus = result.fold(
                        onSuccess = { ok -> "OK: $ok" },
                        onFailure = { err -> "Error: ${err.message}" },
                    ),
                )
            }
        }
    }

    fun clearSecret(secretKey: String) {
        container.secretVault.removeSecret(secretKey)
        refreshSecretFlags()
    }

    fun testActiveAiProvider() {
        viewModelScope.launch {
            _uiState.update { it.copy(connectionTestStatus = "Testing connection...") }
            val engine = container.brain.activeEngine(container.settingsFlow.value)
            val result = engine.testConnection()
            _uiState.update {
                it.copy(
                    connectionTestStatus = result.fold(
                        onSuccess = { ok -> "OK: $ok" },
                        onFailure = { err -> "Failed: ${err.message}" },
                    ),
                )
            }
        }
    }

    fun fetchAvailableModels() {
        viewModelScope.launch {
            _uiState.update { it.copy(connectionTestStatus = "Fetching available models...") }
            val engine = container.brain.activeEngine(container.settingsFlow.value)
            val result = engine.listAvailableModels()
            _uiState.update {
                result.fold(
                    onSuccess = { models ->
                        it.copy(
                            discoveredModels = models.take(25),
                            connectionTestStatus = "Discovered ${models.size} live models.",
                        )
                    },
                    onFailure = { err ->
                        it.copy(connectionTestStatus = "Model discovery failed: ${err.message}")
                    },
                )
            }
        }
    }

    fun fetchElevenLabsVoices() {
        viewModelScope.launch {
            _uiState.update { it.copy(elevenLabsStatus = "Fetching ElevenLabs voices…") }
            val result = container.neuralVoiceSynthesizer.fetchElevenLabsVoices()
            _uiState.update { state ->
                result.fold(
                    onSuccess = { voices ->
                        // If user's account doesn't have the default voice ID, auto-select a crisp FRIDAY/JARVIS voice
                        val currentId = container.settingsFlow.value.elevenLabsVoiceId
                        if (voices.isNotEmpty() && voices.none { it.id == currentId }) {
                            val preferred = voices.firstOrNull {
                                it.label.startsWith("Alice", ignoreCase = true) ||
                                    it.label.startsWith("Sarah", ignoreCase = true) ||
                                    it.label.startsWith("George", ignoreCase = true)
                            } ?: voices.first()
                            updateSettings { it.copy(elevenLabsVoiceId = preferred.id, elevenLabsVoiceName = preferred.label) }
                        }
                        state.copy(
                            elevenLabsVoices = voices.take(30),
                            elevenLabsStatus = "Loaded ${voices.size} ElevenLabs voices.",
                        )
                    },
                    onFailure = { err ->
                        state.copy(elevenLabsStatus = "Voice fetch failed: ${err.message}")
                    },
                )
            }
        }
    }

    fun testVoiceSample() {
        container.wakeWordEngine.stopListeningLoop()
        val s = container.settingsFlow.value
        val nick = s.userNickname.ifBlank { "boss" }
        container.voiceController.speak(
            rawText = "Greetings, $nick. FRIDAY neural voice systems are online and ready whenever you need me.",
            mode = s.voiceEngineMode,
            geminiVoice = s.neuralVoiceName,
            openAiVoice = s.openAiVoiceName,
            elevenLabsVoiceId = s.elevenLabsVoiceId,
            elevenLabsVoiceName = s.elevenLabsVoiceName,
            elevenLabsModelId = s.elevenLabsModelId,
        )
    }

    fun exportDiagnosticText(): String = container.diagnostics.exportReport(_uiState.value.capabilities)

    fun clearDiagnostics() {
        container.diagnostics.clear()
    }

    private fun buildProviderStatusTag(s: AssistantSettings): String = when (s.providerType) {
        AiProviderType.GEMINI -> if (container.secretVault.hasSecret(SecretKeys.GEMINI_API_KEY)) {
            "GEMINI • ${s.geminiModel}"
        } else {
            "GEMINI (KEY NOT SET — LOCAL TOOLS ACTIVE)"
        }
        AiProviderType.OPENAI_COMPATIBLE -> "OPENAI-COMPAT • ${s.openAiModel}"
        AiProviderType.OFFLINE_ONLY -> "OFFLINE LOCAL MODE"
    }

    override fun onCleared() {
        container.release()
        super.onCleared()
    }

    private data class VoiceSnapshot(
        val listening: Boolean,
        val speaking: Boolean,
        val amp: Float,
        val partial: String,
        val voices: List<TtsVoiceOption>,
    )
}
