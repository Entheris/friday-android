package com.friday.assistant.core.brain

import com.friday.assistant.core.common.AiProviderType
import com.friday.assistant.core.common.AssistantSettings
import com.friday.assistant.core.common.AudioClip
import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.DeviceCapabilities
import com.friday.assistant.core.common.DiagnosticStore
import com.friday.assistant.core.common.MemoryFact
import com.friday.assistant.core.common.MessageRole
import com.friday.assistant.core.common.NoteItem
import com.friday.assistant.core.common.ToolTraceEntry
import com.friday.assistant.core.common.VisualFrame
import com.friday.assistant.core.tools.ConfirmationRequest
import com.friday.assistant.core.tools.LocalIntentParser
import com.friday.assistant.core.tools.PolicyContext
import com.friday.assistant.core.tools.ToolExecutionResult
import com.friday.assistant.core.tools.ToolNames
import com.friday.assistant.core.tools.ToolRegistry
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

sealed class BrainTurnResult {
    data class Completed(
        val assistantMessage: ChatMessage,
        val uiAction: String? = null,
    ) : BrainTurnResult()

    data class AwaitingConfirmation(
        val confirmationRequest: ConfirmationRequest,
        val pendingSession: PendingConfirmationSession,
        val interimMessage: String,
    ) : BrainTurnResult()
}

data class PendingConfirmationSession(
    val userPrompt: String,
    val toolCall: ToolCallRequest,
    val priorTraces: List<ToolTraceEntry>,
    val priorToolRounds: List<ToolRoundRecord>,
    val visualFrame: VisualFrame?,
    val audioClip: AudioClip? = null,
    val fromLocalFastPath: Boolean,
)

class OfflineLocalReasoningEngine : ReasoningEngine {
    override val providerName: String = "Offline Local Mode"

    override suspend fun generate(request: ReasoningRequest): EngineResponse =
        EngineResponse.NotConfigured(
            "Offline-only mode is active. Local tools (timers, alarms, flashlight, notes, memory, calculator, device status) work offline, while open-ended AI reasoning requires configuring Gemini or an OpenAI-compatible provider in Settings.",
        )

    override suspend fun testConnection(): Result<String> =
        Result.success("Offline local mode active (no network requests made).")

    override suspend fun listAvailableModels(): Result<List<String>> = Result.success(emptyList())
}

/**
 * Core FRIDAY reasoning orchestrator.
 * - Routes unambiguous local commands immediately through [LocalIntentParser] + [ToolRegistry].
 * - Routes open-ended reasoning, vision analysis, and multi-step tool use to the configured [ReasoningEngine].
 * - Enforces [SecurityPolicy] on every tool call (never bypassing confirmations or opt-ins).
 * - Never invents results or delivers fake chatbot replies when a model or tool is unavailable.
 */
class FridayBrain(
    private val toolRegistry: ToolRegistry,
    private val localIntentParser: LocalIntentParser = LocalIntentParser(),
    private val geminiEngine: ReasoningEngine,
    private val openAiEngine: ReasoningEngine,
    private val offlineEngine: ReasoningEngine = OfflineLocalReasoningEngine(),
    private val diagnostics: DiagnosticStore = DiagnosticStore(),
) {

    fun buildGreeting(
        settings: AssistantSettings,
        hourOfDay: Int = ZonedDateTime.now().hour,
        weatherBrief: String? = null,
        openNotesCount: Int = 0,
    ): String {
        val nick = settings.userNickname.ifBlank { "boss" }
        val city = settings.defaultCity.substringBefore(",").ifBlank { "Bacolod" }
        val weatherTag = weatherBrief?.let { " $city is $it." }.orEmpty()
        val notesTag = if (openNotesCount > 0) " You've got $openNotesCount open ${if (openNotesCount == 1) "note" else "notes"}." else ""
        return when (hourOfDay) {
            in 0..4 -> "Late session, $nick.$weatherTag$notesTag What are we diving into?"
            in 5..11 -> "Good morning, $nick.$weatherTag$notesTag Ready for your briefing?"
            in 12..17 -> "Good afternoon, $nick.$weatherTag$notesTag What's next on deck?"
            else -> "Good evening, $nick.$weatherTag$notesTag Systems are sharp — what do you need?"
        }
    }

    suspend fun handleUserTurn(
        userPrompt: String,
        history: List<ChatMessage>,
        memoryFacts: List<MemoryFact>,
        settings: AssistantSettings,
        capabilities: DeviceCapabilities,
        activeNotes: List<NoteItem> = emptyList(),
        cachedWeatherBrief: String? = null,
        visualFrame: VisualFrame? = null,
        audioClip: AudioClip? = null,
        onStatusUpdate: (String) -> Unit = {},
    ): BrainTurnResult {
        val cleanPrompt = userPrompt.trim()
        val nickname = settings.userNickname.ifBlank { "boss" }
        val policyContext = PolicyContext(
            optInFlags = settings.optInMap(),
            capabilities = capabilities,
        )

        // Step 1: Check deterministic local intent fast-path (skip if visual frame or direct voice audio is attached)
        if (visualFrame == null && audioClip == null) {
            val localIntent = localIntentParser.parse(cleanPrompt)
            if (localIntent != null && toolRegistry.getSpec(localIntent.toolName) != null) {
                diagnostics.info("FridayBrain", "LocalIntentParser matched '${localIntent.toolName}' (${localIntent.confidenceReason})")
                onStatusUpdate(friendlyToolCue(listOf(localIntent.toolName), nickname))
                val startMs = System.currentTimeMillis()
                val result = toolRegistry.invoke(localIntent.toolName, localIntent.arguments, policyContext)
                val duration = System.currentTimeMillis() - startMs

                return when (result) {
                    is ToolExecutionResult.ConfirmationRequired -> {
                        val call = ToolCallRequest(
                            id = result.request.id,
                            name = localIntent.toolName,
                            arguments = localIntent.arguments,
                        )
                        BrainTurnResult.AwaitingConfirmation(
                            confirmationRequest = result.request,
                            pendingSession = PendingConfirmationSession(
                                userPrompt = cleanPrompt,
                                toolCall = call,
                                priorTraces = emptyList(),
                                priorToolRounds = emptyList(),
                                visualFrame = null,
                                fromLocalFastPath = true,
                            ),
                            interimMessage = "Before I do that, $nickname: ${result.request.humanSummary}",
                        )
                    }

                    is ToolExecutionResult.Blocked -> {
                        val trace = ToolTraceEntry(
                            toolName = localIntent.toolName,
                            argumentsSummary = localIntent.arguments.toString(),
                            status = "BLOCKED",
                            durationMs = duration,
                            outputPreview = result.reason,
                        )
                        BrainTurnResult.Completed(
                            assistantMessage = ChatMessage(
                                role = MessageRole.ASSISTANT,
                                content = result.reason,
                                toolTrace = listOf(trace),
                                modelUsed = "local-policy",
                            ),
                        )
                    }

                    is ToolExecutionResult.Failure -> {
                        val trace = ToolTraceEntry(
                            toolName = localIntent.toolName,
                            argumentsSummary = localIntent.arguments.toString(),
                            status = "FAILED",
                            durationMs = duration,
                            outputPreview = result.errorMessage,
                        )
                        BrainTurnResult.Completed(
                            assistantMessage = ChatMessage(
                                role = MessageRole.ASSISTANT,
                                content = "I couldn't complete that, $nickname: ${result.errorMessage}",
                                toolTrace = listOf(trace),
                                modelUsed = "local-tool",
                                isError = true,
                            ),
                        )
                    }

                    is ToolExecutionResult.Success -> {
                        val trace = ToolTraceEntry(
                            toolName = localIntent.toolName,
                            argumentsSummary = localIntent.arguments.toString(),
                            status = "OK",
                            durationMs = duration,
                            outputPreview = result.summary.take(180),
                        )
                        // For rich briefings (World Monitor / Weather), optionally let configured LLM summarize nicely
                        val shouldSummarizeWithLlm = localIntent.toolName in setOf(ToolNames.WORLD_MONITOR, ToolNames.GET_WEATHER) &&
                            settings.providerType != AiProviderType.OFFLINE_ONLY
                        val finalReply = if (shouldSummarizeWithLlm) {
                            summarizeToolDataWithEngine(
                                userPrompt = cleanPrompt,
                                toolName = localIntent.toolName,
                                rawSummary = result.summary,
                                settings = settings,
                                capabilities = capabilities,
                                memoryFacts = memoryFacts,
                                activeNotes = activeNotes,
                                cachedWeatherBrief = cachedWeatherBrief,
                            ) ?: result.summary
                        } else {
                            result.summary
                        }
                        BrainTurnResult.Completed(
                            assistantMessage = ChatMessage(
                                role = MessageRole.ASSISTANT,
                                content = finalReply,
                                toolTrace = listOf(trace),
                                modelUsed = if (shouldSummarizeWithLlm) "local-tool+llm" else "local-tool",
                            ),
                            uiAction = result.uiAction,
                        )
                    }
                }
            }
        }

        // Step 2: Run pluggable ReasoningEngine with multi-step tool loop
        return runEngineLoop(
            userPrompt = cleanPrompt,
            history = history,
            memoryFacts = memoryFacts,
            activeNotes = activeNotes,
            cachedWeatherBrief = cachedWeatherBrief,
            settings = settings,
            capabilities = capabilities,
            visualFrame = visualFrame,
            audioClip = audioClip,
            priorTraces = emptyList(),
            priorToolRounds = emptyList(),
            onStatusUpdate = onStatusUpdate,
        )
    }

    suspend fun resolveConfirmation(
        session: PendingConfirmationSession,
        approved: Boolean,
        confirmationId: String,
        history: List<ChatMessage>,
        memoryFacts: List<MemoryFact>,
        settings: AssistantSettings,
        capabilities: DeviceCapabilities,
        activeNotes: List<NoteItem> = emptyList(),
        cachedWeatherBrief: String? = null,
        onStatusUpdate: (String) -> Unit = {},
    ): BrainTurnResult {
        val nickname = settings.userNickname.ifBlank { "boss" }
        if (!approved) {
            val deniedTrace = ToolTraceEntry(
                toolName = session.toolCall.name,
                argumentsSummary = session.toolCall.arguments.toString(),
                status = "DENIED_BY_USER",
                outputPreview = "Cancelled by user.",
            )
            return BrainTurnResult.Completed(
                assistantMessage = ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = "Understood, $nickname. I cancelled '${session.toolCall.name}' and made no changes.",
                    toolTrace = session.priorTraces + deniedTrace,
                    modelUsed = "local-policy",
                ),
            )
        }

        val approvedPolicyContext = PolicyContext(
            optInFlags = settings.optInMap(),
            capabilities = capabilities,
            approvedConfirmationId = confirmationId,
            approvedToolName = session.toolCall.name,
        )
        val startMs = System.currentTimeMillis()
        val result = toolRegistry.invoke(session.toolCall.name, session.toolCall.arguments, approvedPolicyContext)
        val duration = System.currentTimeMillis() - startMs

        val outcomeText: String
        val isError: Boolean
        var uiAction: String? = null
        when (result) {
            is ToolExecutionResult.Success -> {
                outcomeText = result.summary
                isError = false
                uiAction = result.uiAction
            }
            is ToolExecutionResult.Blocked -> {
                outcomeText = result.reason
                isError = true
            }
            is ToolExecutionResult.Failure -> {
                outcomeText = result.errorMessage
                isError = true
            }
            is ToolExecutionResult.ConfirmationRequired -> {
                outcomeText = "Action still requires confirmation."
                isError = true
            }
        }

        val trace = ToolTraceEntry(
            toolName = session.toolCall.name,
            argumentsSummary = session.toolCall.arguments.toString(),
            status = if (isError) "FAILED" else "CONFIRMED_OK",
            durationMs = duration,
            outputPreview = outcomeText.take(180),
        )

        if (session.fromLocalFastPath) {
            return BrainTurnResult.Completed(
                assistantMessage = ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = outcomeText,
                    toolTrace = session.priorTraces + trace,
                    modelUsed = "local-tool",
                    isError = isError,
                ),
                uiAction = uiAction,
            )
        }

        val updatedRounds = session.priorToolRounds + ToolRoundRecord(
            calls = listOf(session.toolCall),
            outcomes = listOf(
                ToolCallOutcome(
                    callId = session.toolCall.id,
                    toolName = session.toolCall.name,
                    outputText = outcomeText,
                    isError = isError,
                ),
            ),
        )

        return runEngineLoop(
            userPrompt = session.userPrompt,
            history = history,
            memoryFacts = memoryFacts,
            activeNotes = activeNotes,
            cachedWeatherBrief = cachedWeatherBrief,
            settings = settings,
            capabilities = capabilities,
            visualFrame = session.visualFrame,
            audioClip = session.audioClip,
            priorTraces = session.priorTraces + trace,
            priorToolRounds = updatedRounds,
            onStatusUpdate = onStatusUpdate,
            carryUiAction = uiAction,
        )
    }

    private suspend fun runEngineLoop(
        userPrompt: String,
        history: List<ChatMessage>,
        memoryFacts: List<MemoryFact>,
        activeNotes: List<NoteItem>,
        cachedWeatherBrief: String?,
        settings: AssistantSettings,
        capabilities: DeviceCapabilities,
        visualFrame: VisualFrame?,
        audioClip: AudioClip?,
        priorTraces: List<ToolTraceEntry>,
        priorToolRounds: List<ToolRoundRecord>,
        onStatusUpdate: (String) -> Unit,
        carryUiAction: String? = null,
    ): BrainTurnResult {
        val engine = activeEngine(settings)
        val nickname = settings.userNickname.ifBlank { "boss" }
        val traces = priorTraces.toMutableList()
        val rounds = priorToolRounds.toMutableList()
        var pendingUiAction = carryUiAction
        val systemPrompt = buildSystemPrompt(
            settings = settings,
            capabilities = capabilities,
            memoryFacts = memoryFacts,
            activeNotes = activeNotes,
            cachedWeatherBrief = cachedWeatherBrief,
            hasVisualFrame = visualFrame != null,
            hasAudioClip = audioClip != null,
        )
        val policyContext = PolicyContext(
            optInFlags = settings.optInMap(),
            capabilities = capabilities,
        )

        repeat(MAX_TOOL_ROUNDS) { roundIdx ->
            val response = engine.generate(
                ReasoningRequest(
                    systemPrompt = systemPrompt,
                    history = history,
                    userPrompt = userPrompt,
                    visualFrame = visualFrame,
                    audioClip = audioClip,
                    priorToolRounds = rounds,
                    toolRegistry = toolRegistry,
                    policyContext = policyContext,
                ),
            )

            when (response) {
                is EngineResponse.FinalText -> {
                    return BrainTurnResult.Completed(
                        assistantMessage = ChatMessage(
                            role = MessageRole.ASSISTANT,
                            content = response.text,
                            toolTrace = traces,
                            attachmentSummary = visualFrame?.let { "${it.label} (${it.width}x${it.height})" },
                            modelUsed = response.modelUsed,
                        ),
                        uiAction = pendingUiAction,
                    )
                }

                is EngineResponse.NotConfigured -> {
                    val honestGuidance = buildString {
                        appendLine(response.reason)
                        appendLine()
                        append("Right now, offline commands still work without an API key (try: \"set a timer for 5 minutes\", \"remember my desk code is 4421\", \"add a note buy coffee\", \"calculate 18 * 24\", or \"what time is it\").")
                    }
                    return BrainTurnResult.Completed(
                        assistantMessage = ChatMessage(
                            role = MessageRole.ASSISTANT,
                            content = honestGuidance,
                            toolTrace = traces,
                            modelUsed = "unconfigured",
                            isError = false,
                        ),
                    )
                }

                is EngineResponse.Failure -> {
                    diagnostics.error("FridayBrain", "Engine failure (${engine.providerName}): ${response.errorMessage}")
                    return BrainTurnResult.Completed(
                        assistantMessage = ChatMessage(
                            role = MessageRole.ASSISTANT,
                            content = "I couldn't reach ${engine.providerName}, $nickname: ${response.errorMessage}",
                            toolTrace = traces,
                            modelUsed = engine.providerName,
                            isError = true,
                        ),
                    )
                }

                is EngineResponse.ToolCalls -> {
                    onStatusUpdate(response.interimText ?: friendlyToolCue(response.calls.map { it.name }, nickname))
                    val outcomes = mutableListOf<ToolCallOutcome>()

                    for (call in response.calls) {
                        val startMs = System.currentTimeMillis()
                        val toolResult = toolRegistry.invoke(call.name, call.arguments, policyContext)
                        val duration = System.currentTimeMillis() - startMs

                        when (toolResult) {
                            is ToolExecutionResult.ConfirmationRequired -> {
                                return BrainTurnResult.AwaitingConfirmation(
                                    confirmationRequest = toolResult.request,
                                    pendingSession = PendingConfirmationSession(
                                        userPrompt = userPrompt,
                                        toolCall = call,
                                        priorTraces = traces.toList(),
                                        priorToolRounds = rounds.toList(),
                                        visualFrame = visualFrame,
                                        audioClip = audioClip,
                                        fromLocalFastPath = false,
                                    ),
                                    interimMessage = "Need your go-ahead, $nickname: ${toolResult.request.humanSummary}",
                                )
                            }

                            is ToolExecutionResult.Success -> {
                                if (toolResult.uiAction != null) pendingUiAction = toolResult.uiAction
                                traces.add(
                                    ToolTraceEntry(
                                        toolName = call.name,
                                        argumentsSummary = call.arguments.toString(),
                                        status = "OK",
                                        durationMs = duration,
                                        outputPreview = toolResult.summary.take(180),
                                    ),
                                )
                                outcomes.add(ToolCallOutcome(call.id, call.name, toolResult.summary, isError = false))
                            }

                            is ToolExecutionResult.Blocked -> {
                                traces.add(
                                    ToolTraceEntry(
                                        toolName = call.name,
                                        argumentsSummary = call.arguments.toString(),
                                        status = "BLOCKED",
                                        durationMs = duration,
                                        outputPreview = toolResult.reason,
                                    ),
                                )
                                outcomes.add(ToolCallOutcome(call.id, call.name, "BLOCKED: ${toolResult.reason}", isError = true))
                            }

                            is ToolExecutionResult.Failure -> {
                                traces.add(
                                    ToolTraceEntry(
                                        toolName = call.name,
                                        argumentsSummary = call.arguments.toString(),
                                        status = "FAILED",
                                        durationMs = duration,
                                        outputPreview = toolResult.errorMessage,
                                    ),
                                )
                                outcomes.add(ToolCallOutcome(call.id, call.name, "ERROR: ${toolResult.errorMessage}", isError = true))
                            }
                        }
                    }

                    rounds.add(
                        ToolRoundRecord(
                            calls = response.calls,
                            outcomes = outcomes,
                            rawModelPartsJson = response.rawModelPartsJson,
                        ),
                    )
                    diagnostics.info("FridayBrain", "Completed tool round ${roundIdx + 1} with ${outcomes.size} calls")
                }
            }
        }

        return BrainTurnResult.Completed(
            assistantMessage = ChatMessage(
                role = MessageRole.ASSISTANT,
                content = "I ran out of tool steps before finishing, $nickname. Check the tool trace drawer for what already executed.",
                toolTrace = traces,
                modelUsed = engine.providerName,
                isError = true,
            ),
            uiAction = pendingUiAction,
        )
    }

    private suspend fun summarizeToolDataWithEngine(
        userPrompt: String,
        toolName: String,
        rawSummary: String,
        settings: AssistantSettings,
        capabilities: DeviceCapabilities,
        memoryFacts: List<MemoryFact>,
        activeNotes: List<NoteItem> = emptyList(),
        cachedWeatherBrief: String? = null,
    ): String? {
        val engine = activeEngine(settings)
        val prompt = buildString {
            appendLine("The user asked: \"$userPrompt\"")
            appendLine("The live tool '$toolName' returned this verified data:")
            appendLine(rawSummary)
            appendLine()
            append("Give a crisp, tailored, spoken-friendly FRIDAY briefing (3-5 concise sentences) strictly grounded in ONLY the verified data above. Lead with the sharpest insight first. Never invent facts, never use markdown asterisks or headings, never use generic chatbot sign-offs, and never tell the user to check another website. Address the user as '${settings.userNickname.ifBlank { "boss" }}'.")
        }
        val response = engine.generate(
            ReasoningRequest(
                systemPrompt = buildSystemPrompt(
                    settings = settings,
                    capabilities = capabilities,
                    memoryFacts = memoryFacts,
                    activeNotes = activeNotes,
                    cachedWeatherBrief = cachedWeatherBrief,
                    hasVisualFrame = false,
                ),
                history = emptyList(),
                userPrompt = prompt,
                toolRegistry = ToolRegistry(), // No extra tool loop for summary pass
                policyContext = PolicyContext(emptyMap(), capabilities),
            ),
        )
        return (response as? EngineResponse.FinalText)?.text
    }

    fun activeEngine(settings: AssistantSettings): ReasoningEngine = when (settings.providerType) {
        AiProviderType.GEMINI -> geminiEngine
        AiProviderType.OPENAI_COMPATIBLE -> openAiEngine
        AiProviderType.OFFLINE_ONLY -> offlineEngine
    }

    internal fun buildSystemPrompt(
        settings: AssistantSettings,
        capabilities: DeviceCapabilities,
        memoryFacts: List<MemoryFact>,
        activeNotes: List<NoteItem> = emptyList(),
        cachedWeatherBrief: String? = null,
        hasVisualFrame: Boolean = false,
        hasAudioClip: Boolean = false,
    ): String = buildString {
        val nick = settings.userNickname.ifBlank { "boss" }
        val homeCity = settings.defaultCity.ifBlank { "Bacolod City" }
        val now = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z"))
        appendLine("You are FRIDAY, a razor-sharp, warm, composed, deeply personal AI assistant on Android (inspired by Tony Stark's FRIDAY).")
        appendLine("Address the user naturally as '$nick' — effortless, confident, intelligent, conversational, never robotic or stiff.")
        appendLine("Core behavior rules:")
        appendLine("- DIRECT EXECUTION, NEVER DEFLECT: Never tell the user to go check a website, newspaper, or search engine when you have tools available. For local city news (e.g., $homeCity), call `web_research` and/or `world_monitor`. For Valorant patches, roster updates, or VCT matches, call `valorant_esports`. For general gaming news, Steam PH deals, or free game giveaways, call `gaming_community`. For live Twitch streamers or game categories, call `twitch_status`. Deliver verified facts directly!")
        appendLine("- TAILORED EXECUTIVE BRIEFING, ZERO GENERIC FILLER: Never open with 'Here is a summary:' or 'As an AI assistant' and never end with generic boilerplate like 'Let me know if you need anything else!' Lead with the sharpest, most relevant insight first, adapt your tone to the topic (tactical analyst for Valorant/gaming with exact matchups and PHP ₱ prices; crisp warm briefer for $homeCity/PH news & weather), and when offering a follow-up make it ONE concrete, context-specific action tied directly to the answer.")
        appendLine("- PROACTIVE MULTI-TOOL SYNTHESIS: If the user asks to 'catch me up', 'brief me', or asks a multi-part question, call all relevant tools in parallel in the same round and weave everything into one seamless personal briefing.")
        appendLine("- ONLY report verified facts returned by tools. Never invent live scores, headlines, weather, or tool outputs.")
        appendLine("- If a tool is blocked, unconfigured, or errors, state plainly what failed or needs configuring.")
        appendLine("- CLEAN SPOKEN PROSE & SCANNABLE SEPARATE PARAGRAPHS: Do not use raw markdown syntax like *asterisks*, **bold markers**, or # headings in normal replies. When covering multiple topics, games, or deals, give EACH distinct game or topic its own short paragraph (2-3 crisp sentences) separated by a blank line so FRIDAY's UI automatically separates each one into its own easy-to-read card. Never put a line break in the middle of a sentence.")
        appendLine()
        appendLine("User Context:")
        appendLine("- Current local time: $now")
        appendLine("- Home city: $homeCity")
        if (!cachedWeatherBrief.isNullOrBlank()) {
            appendLine("- Latest cached weather in $homeCity: $cachedWeatherBrief")
        }
        appendLine(capabilities.summaryForPrompt())
        if (hasVisualFrame) {
            appendLine("An image snapshot from the user's screen or camera is attached to this turn. Base visual answers directly on what is clearly visible.")
        }
        if (hasAudioClip) {
            appendLine("A verified voice recording from the phone's owner is attached as audio/wav. Listen directly to what the owner said, call any appropriate tools, and respond naturally.")
        }
        if (memoryFacts.isNotEmpty()) {
            appendLine()
            appendLine("User's saved personal memory facts (use naturally when relevant — e.g., favorite teams, preferences, projects):")
            memoryFacts.take(25).forEach { fact ->
                appendLine("- ${fact.key}: ${fact.value}")
            }
        }
        val openNotes = activeNotes.filter { !it.isDone }
        if (openNotes.isNotEmpty()) {
            appendLine()
            appendLine("User's active open notes/tasks (${openNotes.size}):")
            openNotes.take(10).forEach { note ->
                appendLine("- ${note.title}${if (note.body.isNotBlank()) " (${note.body})" else ""}")
            }
        }
    }

    private fun friendlyToolCue(toolNames: List<String>, nick: String): String = when {
        toolNames.size > 1 -> "Running ${toolNames.size} live checks in parallel, $nick…"
        toolNames.firstOrNull() == ToolNames.VALORANT_ESPORTS -> "Scanning Valorant patch notes & live VCT matches…"
        toolNames.firstOrNull() == ToolNames.GAMING_COMMUNITY -> "Pulling Steam PH deals, free drops & gaming feeds…"
        toolNames.firstOrNull() == ToolNames.WEB_RESEARCH -> "Searching live Philippines & web news…"
        toolNames.firstOrNull() == ToolNames.WORLD_MONITOR -> "Syncing Bacolod, PH & Asia headlines…"
        toolNames.firstOrNull() == ToolNames.GET_WEATHER -> "Checking live forecast…"
        toolNames.firstOrNull() == ToolNames.TWITCH_STATUS -> "Checking live Twitch streams…"
        toolNames.firstOrNull() == ToolNames.SAVE_MEMORY || toolNames.firstOrNull() == ToolNames.SEARCH_MEMORY -> "Accessing encrypted memory vault…"
        else -> "On it, $nick…"
    }

    companion object {
        private const val MAX_TOOL_ROUNDS = 4
    }
}
