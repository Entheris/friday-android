package com.friday.assistant

import android.content.Context
import android.util.Log
import com.friday.assistant.core.brain.FridayBrain
import com.friday.assistant.core.brain.GeminiReasoningEngine
import com.friday.assistant.core.brain.OpenAiCompatibleReasoningEngine
import com.friday.assistant.core.common.AssistantSettings
import com.friday.assistant.core.common.CapabilityKey
import com.friday.assistant.core.common.CustomWebhookTool
import com.friday.assistant.core.common.DiagnosticLevel
import com.friday.assistant.core.common.DiagnosticStore
import com.friday.assistant.core.common.MemoryFact
import com.friday.assistant.core.common.NoteItem
import com.friday.assistant.core.common.OptInKeys
import com.friday.assistant.core.common.RelativeDateResolver
import com.friday.assistant.core.memory.AndroidKeyStoreCryptoBox
import com.friday.assistant.core.memory.EncryptedPrefsSecretVault
import com.friday.assistant.core.memory.EventStore
import com.friday.assistant.core.memory.SecretKeys
import com.friday.assistant.core.memory.SecretVault
import com.friday.assistant.core.memory.SqliteEventStore
import com.friday.assistant.core.tools.SafeMathEvaluator
import com.friday.assistant.core.tools.SecurityPolicy
import com.friday.assistant.core.tools.ToolExecutionResult
import com.friday.assistant.core.tools.ToolNames
import com.friday.assistant.core.tools.ToolParameter
import com.friday.assistant.core.tools.ToolRegistry
import com.friday.assistant.core.tools.ToolRiskLevel
import com.friday.assistant.core.tools.ToolSpec
import com.friday.assistant.core.voice.NeuralVoiceSynthesizer
import com.friday.assistant.core.voice.OwnerVoiceprintStore
import com.friday.assistant.core.voice.VoiceController
import com.friday.assistant.core.voice.VoiceUtteranceRecorder
import com.friday.assistant.core.voice.WakeWordEngine
import com.friday.assistant.core.voice.WakeWordProfileStore
import com.friday.assistant.data.SettingsStore
import com.friday.assistant.device.DeviceLocationProvider
import com.friday.assistant.feature.integrations.CustomWebhookClient
import com.friday.assistant.feature.integrations.GamingCommunityClient
import com.friday.assistant.feature.integrations.GamingCommunitySnapshot
import com.friday.assistant.feature.integrations.MusicChartsClient
import com.friday.assistant.feature.integrations.OpenMeteoWeatherClient
import com.friday.assistant.feature.integrations.TwitchClient
import com.friday.assistant.feature.integrations.ValorantEsportsClient
import com.friday.assistant.feature.integrations.ValorantLiveSnapshot
import com.friday.assistant.feature.integrations.WeatherReport
import com.friday.assistant.feature.integrations.WebResearchClient
import com.friday.assistant.feature.integrations.WorldMonitorClient
import com.friday.assistant.feature.integrations.WorldMonitorSnapshot
import com.friday.assistant.feature.notifications.NotificationRepository
import com.friday.assistant.feature.vision.VisualContextRepository
import com.friday.assistant.system.AndroidDeviceActions
import com.friday.assistant.system.DeviceCapabilitiesProbe
import com.friday.assistant.system.DeviceTelemetryProbe
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manual dependency container keeping all components cleanly separated and transparent.
 */
class FridayAppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val diagnostics = DiagnosticStore(
        logSink = { level, tag, message ->
            val logTag = "FRIDAY/$tag"
            when (level) {
                DiagnosticLevel.ERROR -> Log.e(logTag, message)
                DiagnosticLevel.WARN -> Log.w(logTag, message)
                DiagnosticLevel.INFO -> Log.i(logTag, message)
                DiagnosticLevel.DEBUG -> Log.d(logTag, message)
            }
        },
    )
    val settingsStore = SettingsStore(appContext)
    val cryptoBox = AndroidKeyStoreCryptoBox()
    val secretVault: SecretVault = EncryptedPrefsSecretVault(appContext, cryptoBox)
    val eventStore: EventStore = SqliteEventStore(appContext, cryptoBox)
    val deviceActions = AndroidDeviceActions(appContext)
    val deviceLocationProvider = DeviceLocationProvider(appContext)
    private val _settings = MutableStateFlow(settingsStore.load())
    val settingsFlow: StateFlow<AssistantSettings> = _settings.asStateFlow()

    // Single shared OkHttp connection pool & thread dispatcher across all 10 AI/integration clients
    // (cuts idle keep-alive sockets, TLS handshakes, and background thread-pool battery drain).
    private val sharedHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 16
                maxRequestsPerHost = 6
            },
        )
        .connectionPool(ConnectionPool(5, 45, TimeUnit.SECONDS))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val fastFeedHttpClient: OkHttpClient = sharedHttpClient.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .build()

    private val aiEngineHttpClient: OkHttpClient = sharedHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private val ttsHttpClient: OkHttpClient = sharedHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    val neuralVoiceSynthesizer = NeuralVoiceSynthesizer(
        geminiApiKeyProvider = { secretVault.getSecret(SecretKeys.GEMINI_API_KEY) },
        openAiApiKeyProvider = { secretVault.getSecret(SecretKeys.OPENAI_API_KEY) },
        elevenLabsApiKeyProvider = { secretVault.getSecret(SecretKeys.ELEVENLABS_API_KEY) },
        openAiBaseUrlProvider = { _settings.value.openAiBaseUrl },
        httpClient = ttsHttpClient,
        diagnostics = diagnostics,
    )
    val voiceController = VoiceController(appContext, diagnostics, neuralVoiceSynthesizer)
    val ownerVoiceprintStore = OwnerVoiceprintStore(appContext, cryptoBox)
    val voiceUtteranceRecorder = VoiceUtteranceRecorder()
    val wakeWordProfileStore = WakeWordProfileStore(appContext)
    val wakeWordEngine = WakeWordEngine(wakeWordProfileStore)

    private val _latestWorldMonitor = MutableStateFlow<WorldMonitorSnapshot?>(null)
    val latestWorldMonitor: StateFlow<WorldMonitorSnapshot?> = _latestWorldMonitor.asStateFlow()

    private val _latestWeather = MutableStateFlow<WeatherReport?>(null)
    val latestWeather: StateFlow<WeatherReport?> = _latestWeather.asStateFlow()

    private val _latestGamingSnapshot = MutableStateFlow<GamingCommunitySnapshot?>(null)
    val latestGamingSnapshot: StateFlow<GamingCommunitySnapshot?> = _latestGamingSnapshot.asStateFlow()

    private val _latestValorantPulse = MutableStateFlow<String?>(null)
    val latestValorantPulse: StateFlow<String?> = _latestValorantPulse.asStateFlow()

    private val _latestValorantSnapshot = MutableStateFlow<ValorantLiveSnapshot?>(null)
    val latestValorantSnapshot: StateFlow<ValorantLiveSnapshot?> = _latestValorantSnapshot.asStateFlow()

    val weatherClient = OpenMeteoWeatherClient(httpClient = fastFeedHttpClient)
    val worldMonitorClient = WorldMonitorClient(httpClient = fastFeedHttpClient)
    val webResearchClient = WebResearchClient(httpClient = fastFeedHttpClient)
    val gamingCommunityClient = GamingCommunityClient(httpClient = fastFeedHttpClient)
    val musicChartsClient = MusicChartsClient(httpClient = fastFeedHttpClient)
    val twitchClient = TwitchClient(
        clientIdProvider = { secretVault.getSecret(SecretKeys.TWITCH_CLIENT_ID) },
        accessTokenProvider = { secretVault.getSecret(SecretKeys.TWITCH_ACCESS_TOKEN) },
        httpClient = fastFeedHttpClient,
    )
    val valorantClient = ValorantEsportsClient(
        endpointUrlProvider = { _settings.value.valorantEndpointUrl },
        apiKeyProvider = { secretVault.getSecret(SecretKeys.VALORANT_API_KEY) },
        httpClient = fastFeedHttpClient,
    )
    val customWebhookClient = CustomWebhookClient(httpClient = sharedHttpClient)

    val geminiEngine = GeminiReasoningEngine(
        apiKeyProvider = { secretVault.getSecret(SecretKeys.GEMINI_API_KEY) },
        modelProvider = { _settings.value.geminiModel },
        httpClient = aiEngineHttpClient,
        diagnostics = diagnostics,
        onModelAutoSelected = { workingModel ->
            updateSettings(_settings.value.copy(geminiModel = workingModel))
        },
    )
    val openAiEngine = OpenAiCompatibleReasoningEngine(
        apiKeyProvider = { secretVault.getSecret(SecretKeys.OPENAI_API_KEY) },
        baseUrlProvider = { _settings.value.openAiBaseUrl },
        modelProvider = { _settings.value.openAiModel },
        httpClient = aiEngineHttpClient,
        diagnostics = diagnostics,
    )

    val toolRegistry = ToolRegistry(SecurityPolicy())
    val brain = FridayBrain(
        toolRegistry = toolRegistry,
        geminiEngine = geminiEngine,
        openAiEngine = openAiEngine,
        diagnostics = diagnostics,
    )

    init {
        VisualContextRepository.diagnostics = diagnostics
        NotificationRepository.isOptedIn = _settings.value.optInNotifications
        registerBuiltInTools()
    }

    fun updateSettings(newSettings: AssistantSettings) {
        _settings.value = newSettings
        settingsStore.save(newSettings)
        NotificationRepository.isOptedIn = newSettings.optInNotifications
        voiceController.applyTtsConfig(
            preferredVoiceName = newSettings.ttsVoiceName,
            speechRate = newSettings.ttsSpeechRate,
            pitch = newSettings.ttsPitch,
        )
    }

    fun probeCapabilities() = DeviceCapabilitiesProbe.probe(
        context = appContext,
        ttsReady = voiceController.ttsAvailable.value,
    )

    fun probeTelemetry(lastLatencyMs: Long = 0L, verifiedChecksSessionCount: Int = 0) =
        DeviceTelemetryProbe.capture(
            context = appContext,
            lastResponseLatencyMs = lastLatencyMs,
            verifiedChecksSessionCount = verifiedChecksSessionCount,
        )

    private fun registerBuiltInTools() {
        // --- Local Device Actions ---
        toolRegistry.register(
            ToolSpec(
                name = ToolNames.SET_TIMER,
                displayName = "Set Timer",
                description = "Set a countdown timer in the Android Clock app.",
                category = "Device",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(
                    ToolParameter("seconds", "string", "Duration in seconds", required = true),
                    ToolParameter("label", "string", "Optional timer label"),
                ),
            ),
        ) { args ->
            val sec = args["seconds"]?.toIntOrNull()
                ?: return@register ToolExecutionResult.Failure("Invalid timer duration '${args["seconds"]}'.")
            deviceActions.setTimer(sec, args["label"]).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Failed to set timer") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.SET_ALARM,
                displayName = "Set Alarm",
                description = "Set an alarm in the Android Clock app using 24-hour time.",
                category = "Device",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(
                    ToolParameter("hour", "string", "Hour 0-23", required = true),
                    ToolParameter("minute", "string", "Minute 0-59", required = true),
                    ToolParameter("label", "string", "Optional alarm label"),
                ),
            ),
        ) { args ->
            val h = args["hour"]?.toIntOrNull() ?: return@register ToolExecutionResult.Failure("Invalid hour.")
            val m = args["minute"]?.toIntOrNull() ?: 0
            deviceActions.setAlarm(h, m, args["label"]).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Failed to set alarm") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.TOGGLE_FLASHLIGHT,
                displayName = "Toggle Flashlight",
                description = "Turn the phone flashlight/torch on, off, or toggle it.",
                category = "Device",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                requiredCapability = CapabilityKey.FLASHLIGHT,
                parameters = listOf(ToolParameter("state", "string", "'true', 'false', or 'toggle'")),
            ),
        ) { args ->
            deviceActions.toggleFlashlight(args["state"] ?: "toggle").fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Flashlight unavailable") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.OPEN_APP,
                displayName = "Launch App",
                description = "Launch an installed Android app by name.",
                category = "Device",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(ToolParameter("app_name", "string", "Display name of the app", required = true)),
            ),
        ) { args ->
            val appName = args["app_name"].orEmpty()
            deviceActions.openAppByName(appName).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Could not launch app") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.PLAY_MUSIC,
                displayName = "Play Music (Spotify / Player)",
                description = "Directly start playing a song or artist on Spotify (resolves exact Spotify Track ID for instant playback) or YouTube Music.",
                category = "Device",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(
                    ToolParameter("query", "string", "Song title and optional artist, e.g. 'Multo' or 'Alice by GDEE'", required = true),
                    ToolParameter("app", "string", "Optional music app name: spotify or youtube music"),
                ),
            ),
        ) { args ->
            val query = args["query"].orEmpty().trim()
            val appHint = args["app"].orEmpty().trim()
            val wantYouTubeMusic = appHint.contains("youtube", ignoreCase = true) || appHint.equals("yt music", ignoreCase = true)
            val resolved = if (!wantYouTubeMusic && query.isNotBlank()) {
                runCatching { musicChartsClient.resolveSpotifyTrack(query) }.getOrNull()
            } else {
                null
            }
            if (resolved != null) {
                diagnostics.info("PlayMusic", "Resolved '$query' -> spotify:track:${resolved.trackId} (${resolved.title} - ${resolved.artist} via ${resolved.source})")
            }
            deviceActions.playMusic(
                query = query,
                appHint = appHint,
                spotifyTrackId = resolved?.trackId,
                resolvedTitle = resolved?.title,
                resolvedArtist = resolved?.artist,
            ).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Could not play music") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.DEVICE_STATUS,
                displayName = "Device & Clock Status",
                description = "Get current local date/time, battery percentage, network state, and Android model info.",
                category = "Device",
                riskLevel = ToolRiskLevel.READ_ONLY,
            ),
        ) {
            ToolExecutionResult.Success(deviceActions.getDeviceStatus(probeCapabilities()))
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.CALCULATE,
                displayName = "Calculator",
                description = "Evaluate an exact arithmetic expression (+, -, *, /, parentheses).",
                category = "Utility",
                riskLevel = ToolRiskLevel.READ_ONLY,
                parameters = listOf(ToolParameter("expression", "string", "Math expression, e.g. (24 * 7) + 12", required = true)),
            ),
        ) { args ->
            val expr = args["expression"].orEmpty()
            SafeMathEvaluator.evaluate(expr).fold(
                onSuccess = { value ->
                    val formatted = if (value % 1.0 == 0.0) value.toLong().toString() else String.format("%.6f", value).trimEnd('0').trimEnd('.')
                    ToolExecutionResult.Success("$expr = $formatted")
                },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Invalid math expression") },
            )
        }

        // --- Encrypted Local Memory & Notes ---
        toolRegistry.register(
            ToolSpec(
                name = ToolNames.SAVE_MEMORY,
                displayName = "Save Local Memory",
                description = "Store a user-requested fact locally in FRIDAY's encrypted memory store.",
                category = "Memory",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(
                    ToolParameter("key", "string", "Short topic/key", required = true),
                    ToolParameter("value", "string", "Fact to remember", required = true),
                    ToolParameter("category", "string", "Optional category"),
                ),
            ),
        ) { args ->
            val key = args["key"]?.trim().orEmpty()
            val value = args["value"]?.trim().orEmpty()
            if (key.isEmpty() || value.isEmpty()) {
                return@register ToolExecutionResult.Failure("Both key and value are required to save memory.")
            }
            eventStore.upsertFact(MemoryFact(key = key, value = value, category = args["category"]?.ifBlank { "general" } ?: "general"))
            ToolExecutionResult.Success("Noted — saved '$key' as '$value' in encrypted local memory.")
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.SEARCH_MEMORY,
                displayName = "Search Memory",
                description = "Search facts saved in FRIDAY's encrypted local memory.",
                category = "Memory",
                riskLevel = ToolRiskLevel.READ_ONLY,
                parameters = listOf(ToolParameter("query", "string", "Search query (empty returns all facts)")),
            ),
        ) { args ->
            val matches = eventStore.searchFacts(args["query"].orEmpty())
            if (matches.isEmpty()) {
                ToolExecutionResult.Success("No matching facts stored in local memory.")
            } else {
                val lines = matches.joinToString("\n") { "- ${it.key}: ${it.value}" }
                ToolExecutionResult.Success("Local memory (${matches.size}):\n$lines")
            }
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.FORGET_MEMORY,
                displayName = "Delete Memory Fact",
                description = "Delete a specific stored fact from local memory by key.",
                category = "Memory",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(ToolParameter("key", "string", "Key of the fact to forget", required = true)),
            ),
        ) { args ->
            val key = args["key"]?.trim().orEmpty()
            val deleted = eventStore.deleteFactByKey(key)
            if (deleted) {
                ToolExecutionResult.Success("Deleted '$key' from local memory.")
            } else {
                ToolExecutionResult.Success("I couldn't find a saved memory fact named '$key'.")
            }
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.WIPE_MEMORY,
                displayName = "Wipe All Local Memory",
                description = "Permanently erase all stored facts, notes, and chat history from FRIDAY's local store.",
                category = "Memory",
                riskLevel = ToolRiskLevel.CONSEQUENTIAL_CONFIRM,
                confirmationSummaryBuilder = { "Permanently delete ALL saved memory facts, notes, and conversation history from this device." },
            ),
        ) {
            eventStore.wipeAllData()
            ToolExecutionResult.Success("All local memory facts, notes, and conversation history have been wiped.")
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.ADD_NOTE,
                displayName = "Add Note / Reminder",
                description = "Save a local encrypted note or to-do item.",
                category = "Notes",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(
                    ToolParameter("title", "string", "Note title", required = true),
                    ToolParameter("body", "string", "Optional details"),
                ),
            ),
        ) { args ->
            val title = args["title"]?.trim().orEmpty()
            if (title.isEmpty()) return@register ToolExecutionResult.Failure("Note title cannot be empty.")
            val body = args["body"]?.trim().orEmpty()
            val resolved = RelativeDateResolver.resolve("$title $body")
            val item = NoteItem(
                title = title,
                body = body,
                dueDateIso = resolved?.isoDate.orEmpty(),
                dueDateLabel = resolved?.fullLabel().orEmpty(),
            )
            eventStore.upsertNote(item)
            if (resolved != null) {
                val countdown = RelativeDateResolver.formatCountdown(resolved.isoDate)
                val cdTag = if (countdown.isNotBlank()) " ($countdown)" else ""
                ToolExecutionResult.Success("Noted — added \"$title\" scheduled for ${resolved.fullLabel()}$cdTag.")
            } else {
                ToolExecutionResult.Success("Noted — added \"$title\" to your personal list.")
            }
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.LIST_NOTES,
                displayName = "List Notes",
                description = "List active notes and reminders stored locally.",
                category = "Notes",
                riskLevel = ToolRiskLevel.READ_ONLY,
            ),
        ) {
            val notes = eventStore.listNotes()
            if (notes.isEmpty()) {
                ToolExecutionResult.Success("You have no saved notes yet.")
            } else {
                val lines = notes.take(12).joinToString("\n") { n ->
                    val box = if (n.isDone) "[x]" else "[ ]"
                    val datePart = if (n.dueDateLabel.isNotBlank()) {
                        val cd = RelativeDateResolver.formatCountdown(n.dueDateIso)
                        " (${n.dueDateLabel}${if (cd.isNotBlank()) " · $cd" else ""})"
                    } else {
                        ""
                    }
                    "$box ${n.title}${if (n.body.isNotBlank()) " — ${n.body}" else ""}$datePart"
                }
                ToolExecutionResult.Success("Your notes (${notes.size}):\n$lines")
            }
        }

        // --- Confirmation-Gated Communications & Calendar ---
        toolRegistry.register(
            ToolSpec(
                name = ToolNames.DRAFT_SMS,
                displayName = "Draft SMS Message",
                description = "Open the phone's SMS app with a pre-filled recipient and message for user review.",
                category = "Communication",
                riskLevel = ToolRiskLevel.CONSEQUENTIAL_CONFIRM,
                requiredCapability = CapabilityKey.TELEPHONY,
                parameters = listOf(
                    ToolParameter("recipient", "string", "Phone number", required = true),
                    ToolParameter("message", "string", "SMS text body", required = true),
                ),
                confirmationSummaryBuilder = { args ->
                    "Open SMS composer to ${args["recipient"]} with message: \"${args["message"]}\""
                },
            ),
        ) { args ->
            deviceActions.draftSms(args["recipient"].orEmpty(), args["message"].orEmpty()).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Could not draft SMS") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.DRAFT_CALL,
                displayName = "Open Phone Dialer",
                description = "Open the Android dialer pre-filled with a phone number (does not place call without tap).",
                category = "Communication",
                riskLevel = ToolRiskLevel.CONSEQUENTIAL_CONFIRM,
                requiredCapability = CapabilityKey.TELEPHONY,
                parameters = listOf(ToolParameter("phone_number", "string", "Phone number to dial", required = true)),
                confirmationSummaryBuilder = { args -> "Open phone dialer for ${args["phone_number"]}" },
            ),
        ) { args ->
            deviceActions.draftCall(args["phone_number"].orEmpty()).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Could not open dialer") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.DRAFT_EMAIL,
                displayName = "Draft Email",
                description = "Open the phone's email app with a pre-filled draft.",
                category = "Communication",
                riskLevel = ToolRiskLevel.CONSEQUENTIAL_CONFIRM,
                parameters = listOf(
                    ToolParameter("to", "string", "Recipient email", required = true),
                    ToolParameter("subject", "string", "Subject line", required = true),
                    ToolParameter("body", "string", "Email message body", required = true),
                ),
                confirmationSummaryBuilder = { args ->
                    "Open email draft to ${args["to"]} with subject \"${args["subject"]}\""
                },
            ),
        ) { args ->
            deviceActions.draftEmail(args["to"].orEmpty(), args["subject"].orEmpty(), args["body"].orEmpty()).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Could not open email app") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.CREATE_CALENDAR_EVENT,
                displayName = "Create Calendar Event",
                description = "Open the phone's Calendar app to add a new event.",
                category = "Productivity",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(
                    ToolParameter("title", "string", "Event title", required = true),
                    ToolParameter("description", "string", "Optional details"),
                ),
            ),
        ) { args ->
            deviceActions.createCalendarEvent(args["title"].orEmpty(), args["description"].orEmpty(), null).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Could not open Calendar") },
            )
        }

        // --- Opt-in Network & Live Integrations ---
        toolRegistry.register(
            ToolSpec(
                name = ToolNames.GET_WEATHER,
                displayName = "Live Weather (Open-Meteo)",
                description = "Fetch live current weather and today's high/low for a city using Open-Meteo.",
                category = "Integrations",
                riskLevel = ToolRiskLevel.EXTERNAL_NETWORK,
                optInKey = OptInKeys.WEATHER,
                parameters = listOf(ToolParameter("city", "string", "City name (defaults to Settings city)")),
            ),
        ) { args ->
            val explicitCity = args["city"]?.trim().orEmpty()
            if (explicitCity.isEmpty()) {
                refreshWeatherAuto().fold(
                    onSuccess = { ToolExecutionResult.Success(it.toBriefString()) },
                    onFailure = { ToolExecutionResult.Failure(it.message ?: "Weather lookup failed") },
                )
            } else {
                val defaultCity = _settings.value.defaultCity.trim()
                val isHomeCity = explicitCity.equals(defaultCity, ignoreCase = true) ||
                    explicitCity.equals(defaultCity.replace(Regex("(?i)\\s+city$"), "").trim(), ignoreCase = true)
                weatherClient.fetchByCity(explicitCity).fold(
                    onSuccess = { report ->
                        if (isHomeCity) {
                            _latestWeather.value = report
                        }
                        ToolExecutionResult.Success(report.toBriefString())
                    },
                    onFailure = { ToolExecutionResult.Failure(it.message ?: "Weather lookup failed") },
                )
            }
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.WORLD_MONITOR,
                displayName = "Bacolod, PH & World Monitor",
                description = "Fetch live headlines from Visayan Daily Star, Digicast Negros (Bacolod/Negros), GMA News, Inquirer, Rappler, Philstar, and BBC Asia.",
                category = "Integrations",
                riskLevel = ToolRiskLevel.EXTERNAL_NETWORK,
                optInKey = OptInKeys.WORLD_MONITOR,
            ),
        ) {
            val snapshot = worldMonitorClient.fetchSnapshot(_settings.value.customRssFeeds, maxPerFeed = 3)
            _latestWorldMonitor.value = snapshot
            ToolExecutionResult.Success(
                summary = snapshot.toBriefingText(maxItems = 10),
                uiAction = UI_ACTION_OPEN_WORLD_MONITOR,
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.WEB_RESEARCH,
                displayName = "Live Web & News Search",
                description = "Search live Google News Philippines, DuckDuckGo, Wikipedia, or read any HTTPS URL for current local/global news, Bacolod updates, sports, or facts.",
                category = "Integrations",
                riskLevel = ToolRiskLevel.EXTERNAL_NETWORK,
                optInKey = OptInKeys.WEB_SEARCH,
                parameters = listOf(ToolParameter("query_or_url", "string", "Search query (e.g. 'Bacolod City news', 'VCT Pacific') or full https:// URL", required = true)),
            ),
        ) { args ->
            webResearchClient.lookupTopicOrUrl(args["query_or_url"].orEmpty()).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Web lookup failed") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.TWITCH_STATUS,
                displayName = "Twitch Live Status",
                description = "Check if a Twitch streamer is live, search live channels, or list top live Twitch streams (overall or by game category like VALORANT).",
                category = "Integrations",
                riskLevel = ToolRiskLevel.EXTERNAL_NETWORK,
                optInKey = OptInKeys.TWITCH,
                parameters = listOf(
                    ToolParameter("channel", "string", "Twitch channel login name (optional)"),
                    ToolParameter("game", "string", "Game/category name, e.g. VALORANT, Dota 2 (optional)"),
                ),
            ),
        ) { args ->
            twitchClient.checkStreamOrTopLive(
                channelLogin = args["channel"].orEmpty(),
                gameName = args["game"].orEmpty(),
            ).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Twitch query failed") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.VALORANT_ESPORTS,
                displayName = "Valorant Updates & Esports",
                description = "Fetch real-time LIVE ongoing Valorant match scores (exact active map & round score), upcoming/recent VCT & tournament matches, live Valorant patch/game version, and VLR.gg news (zero API key required).",
                category = "Integrations",
                riskLevel = ToolRiskLevel.EXTERNAL_NETWORK,
                optInKey = OptInKeys.VALORANT,
                parameters = listOf(
                    ToolParameter("team", "string", "Optional team or matchup filter, e.g. ENVY vs LOUD, Paper Rex, Sentinels"),
                    ToolParameter("focus", "string", "Optional focus: all, live, matches, or updates"),
                ),
            ),
        ) { args ->
            valorantClient.fetchMatches(
                teamFilter = args["team"].orEmpty(),
                focus = args["focus"].orEmpty().ifBlank { "all" },
            ).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Valorant updates query failed") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.GAMING_COMMUNITY,
                displayName = "Gaming Community Updates",
                description = "Fetch live general gaming community news (IGN, PC Gamer, Dexerto), active free game giveaways & drops (GamerPower), and Steam Philippines top sellers & PHP deals.",
                category = "Integrations",
                riskLevel = ToolRiskLevel.EXTERNAL_NETWORK,
                optInKey = OptInKeys.GAMING_COMMUNITY,
                parameters = listOf(
                    ToolParameter("topic", "string", "Optional focus: all, free, steam, deals, or news"),
                ),
            ),
        ) { args ->
            val snap = gamingCommunityClient.fetchSnapshot()
            _latestGamingSnapshot.value = snap
            ToolExecutionResult.Success(snap.toBriefingText(args["topic"].orEmpty()))
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.MUSIC_CHARTS,
                displayName = "Spotify & Music Charts",
                description = "Fetch live ranked Spotify Daily Top Songs (with daily stream counts and chart date) or Apple Music Top Songs for Philippines, Global, US, UK, Japan, Korea, and more.",
                category = "Integrations",
                riskLevel = ToolRiskLevel.EXTERNAL_NETWORK,
                optInKey = OptInKeys.WEB_SEARCH,
                parameters = listOf(
                    ToolParameter("country", "string", "Country or region: philippines (default), global, us, uk, japan, korea, etc."),
                    ToolParameter("platform", "string", "Platform: spotify (default) or apple_music"),
                    ToolParameter("limit", "string", "Number of ranked songs to return (default 10, max 25)"),
                ),
            ),
        ) { args ->
            val limit = args["limit"]?.toIntOrNull()?.coerceIn(1, 25) ?: 10
            musicChartsClient.fetchTopSongs(
                country = args["country"].orEmpty().ifBlank { "philippines" },
                platform = args["platform"].orEmpty().ifBlank { "spotify" },
                limit = limit,
            ).fold(
                onSuccess = { snap -> ToolExecutionResult.Success(snap.toBriefingText(limit)) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Music charts lookup failed") },
            )
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.LIST_NOTIFICATIONS,
                displayName = "Read Recent Notifications",
                description = "Summarize recent opt-in Android notifications (with OTP codes automatically redacted).",
                category = "Context",
                riskLevel = ToolRiskLevel.READ_ONLY,
                optInKey = OptInKeys.NOTIFICATIONS,
                requiredCapability = CapabilityKey.NOTIFICATION_LISTENER,
            ),
        ) {
            ToolExecutionResult.Success(NotificationRepository.summarizeForAssistant())
        }

        toolRegistry.register(
            ToolSpec(
                name = ToolNames.RUN_CUSTOM_WEBHOOK,
                displayName = "Run Custom Webhook",
                description = "Trigger one of the user's custom HTTP webhook automations (Home Assistant, n8n, PC scripts, etc.).",
                category = "Automations",
                riskLevel = ToolRiskLevel.CONSEQUENTIAL_CONFIRM,
                optInKey = OptInKeys.WEBHOOKS,
                parameters = listOf(
                    ToolParameter("webhook_name", "string", "Exact name of the custom webhook", required = true),
                    ToolParameter("input", "string", "Optional payload text substituted into {{input}}"),
                ),
                confirmationSummaryBuilder = { args ->
                    "Trigger custom webhook '${args["webhook_name"]}' with input \"${args["input"].orEmpty()}\""
                },
            ),
        ) { args ->
            val targetName = args["webhook_name"]?.trim().orEmpty()
            val all = eventStore.listWebhooks()
            val match = all.firstOrNull { it.enabled && it.name.equals(targetName, ignoreCase = true) }
                ?: return@register ToolExecutionResult.Failure(
                    "No enabled custom webhook named '$targetName'. Configured: ${all.joinToString { it.name }.ifEmpty { "none" }}.",
                )
            customWebhookClient.execute(match, args["input"].orEmpty()).fold(
                onSuccess = { ToolExecutionResult.Success(it) },
                onFailure = { ToolExecutionResult.Failure(it.message ?: "Webhook failed") },
            )
        }
    }

    suspend fun refreshWorldMonitorDirect(): WorldMonitorSnapshot {
        val snap = worldMonitorClient.fetchSnapshot(_settings.value.customRssFeeds)
        _latestWorldMonitor.value = snap
        return snap
    }

    suspend fun refreshWeatherDirect(city: String = _settings.value.defaultCity, forceRefresh: Boolean = false): Result<WeatherReport> {
        val res = weatherClient.fetchByCity(city, forceRefresh = forceRefresh)
        res.onSuccess { _latestWeather.value = it }
        return res
    }

    /**
     * Uses the user's current coarse location when BOTH optInLocationForWeather is enabled
     * AND Android ACCESS_COARSE_LOCATION permission has been granted; otherwise falls back cleanly to defaultCity.
     */
    suspend fun refreshWeatherAuto(forceRefresh: Boolean = false): Result<WeatherReport> {
        val s = _settings.value
        if (s.optInLocationForWeather && deviceLocationProvider.hasLocationPermission()) {
            val resolved = deviceLocationProvider.getCurrentCoarseLocation { lat, lon ->
                weatherClient.reverseGeocodeCity(lat, lon)
            }
            if (resolved != null) {
                val label = resolved.cityLabel ?: "Current Location"
                val res = weatherClient.fetchByCoordinates(resolved.latitude, resolved.longitude, label)
                if (res.isSuccess) {
                    res.getOrNull()?.let { _latestWeather.value = it }
                    diagnostics.info("Weather", "Loaded live weather for device location: $label")
                    return res
                }
            }
        }
        return refreshWeatherDirect(s.defaultCity, forceRefresh = forceRefresh)
    }

    suspend fun refreshGamingCommunityDirect(forceRefresh: Boolean = false): GamingCommunitySnapshot {
        val snap = gamingCommunityClient.fetchSnapshot(forceRefresh = forceRefresh)
        _latestGamingSnapshot.value = snap
        return snap
    }

    suspend fun refreshValorantPulseDirect(forceRefresh: Boolean = false): Result<String> {
        val snapRes = valorantClient.fetchLiveSnapshot(forceRefresh = forceRefresh)
        snapRes.onSuccess { _latestValorantSnapshot.value = it }
        val res = valorantClient.fetchMatches(focus = "all", forceRefresh = forceRefresh)
        res.onSuccess { _latestValorantPulse.value = it }
        return res
    }

    fun release() {
        wakeWordEngine.stopListeningLoop()
        voiceUtteranceRecorder.cancel()
        voiceController.release()
        runCatching {
            sharedHttpClient.connectionPool.evictAll()
            sharedHttpClient.dispatcher.executorService.shutdown()
        }
    }

    companion object {
        const val UI_ACTION_OPEN_WORLD_MONITOR = "OPEN_WORLD_MONITOR"
    }
}
