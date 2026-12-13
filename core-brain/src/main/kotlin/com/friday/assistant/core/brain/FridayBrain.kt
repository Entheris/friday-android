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
import com.friday.assistant.core.common.RelativeDateResolver
import com.friday.assistant.core.common.ToolTraceEntry
import com.friday.assistant.core.common.VisualFrame
import com.friday.assistant.core.tools.ConfirmationRequest
import com.friday.assistant.core.tools.LocalIntentParser
import com.friday.assistant.core.tools.PolicyContext
import com.friday.assistant.core.tools.ToolExecutionResult
import com.friday.assistant.core.tools.ToolNames
import com.friday.assistant.core.tools.ToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
        weatherCity: String? = null,
    ): String {
        val nick = settings.userNickname.ifBlank { "boss" }
        val city = weatherCity?.substringBefore(",")?.trim().takeUnless { it.isNullOrEmpty() }
            ?: settings.defaultCity.substringBefore(",").ifBlank { "Bacolod" }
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

                    // Execute multi-tool calls CONCURRENTLY when 2+ calls are requested in a single round
                    val executed = if (response.calls.size > 1) {
                        coroutineScope {
                            response.calls.map { call ->
                                async(Dispatchers.IO) {
                                    val startMs = System.currentTimeMillis()
                                    val res = toolRegistry.invoke(call.name, call.arguments, policyContext)
                                    val dur = System.currentTimeMillis() - startMs
                                    Triple(call, res, dur)
                                }
                            }.awaitAll()
                        }
                    } else {
                        response.calls.map { call ->
                            val startMs = System.currentTimeMillis()
                            val res = toolRegistry.invoke(call.name, call.arguments, policyContext)
                            val dur = System.currentTimeMillis() - startMs
                            Triple(call, res, dur)
                        }
                    }

                    for ((call, toolResult, duration) in executed) {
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
                    diagnostics.info("FridayBrain", "Completed tool round ${roundIdx + 1} with ${outcomes.size} calls (parallel=${response.calls.size > 1})")

                    // Instant fast-finish for single direct device-action tools (play_music, open_app, timer, alarm, flashlight):
                    // avoids wasting an extra 1.5-2.5s LLM round-trip just to rephrase "Now playing X on Spotify."!
                    if (outcomes.size == 1 &&
                        !outcomes.first().isError &&
                        outcomes.first().toolName in DIRECT_FINISH_TOOLS
                    ) {
                        val actionSummary = outcomes.first().outputText.trim()
                        if (actionSummary.isNotEmpty()) {
                            return BrainTurnResult.Completed(
                                assistantMessage = ChatMessage(
                                    role = MessageRole.ASSISTANT,
                                    content = actionSummary,
                                    toolTrace = traces,
                                    attachmentSummary = visualFrame?.let { "${it.label} (${it.width}x${it.height})" },
                                    modelUsed = "${response.modelUsed}+direct-action",
                                ),
                                uiAction = pendingUiAction,
                            )
                        }
                    }
                }
            }
        }

        // Final guaranteed synthesis pass: flatten all collected tool outcomes into a pure-text prompt
        // with empty priorToolRounds (Gemini REST API rejects functionCall/functionResponse history when `tools` is omitted!).
        onStatusUpdate("Synthesizing verified answer, $nickname…")
        val gatheredEvidence = rounds.flatMap { it.outcomes }
            .filter { it.outputText.isNotBlank() }
            .mapIndexed { idx, outcome ->
                "[Check ${idx + 1}: ${outcome.toolName}${if (outcome.isError) " (error)" else ""}]\n${outcome.outputText.take(1400)}"
            }
            .joinToString("\n\n")
        val synthesisPrompt = buildString {
            appendLine("The user asked: \"$userPrompt\"")
            appendLine()
            appendLine("Verified live tool results already retrieved:")
            appendLine(gatheredEvidence.ifBlank { "(No detailed snippets returned.)" })
            appendLine()
            append("Give a crisp, direct, honest FRIDAY answer grounded strictly in the verified results above. If the sources give a time window (e.g. late evening to pre-dawn) rather than an exact single minute, state the exact dates/hours reported and note plainly that no narrower minute-level clock time was listed.")
        }
        val finalSynthesis = engine.generate(
            ReasoningRequest(
                systemPrompt = systemPrompt,
                history = history,
                userPrompt = synthesisPrompt,
                visualFrame = null,
                audioClip = null,
                priorToolRounds = emptyList(),
                toolRegistry = ToolRegistry(),
                policyContext = policyContext,
            ),
        )
        if (finalSynthesis is EngineResponse.FinalText) {
            return BrainTurnResult.Completed(
                assistantMessage = ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = finalSynthesis.text,
                    toolTrace = traces,
                    attachmentSummary = visualFrame?.let { "${it.label} (${it.width}x${it.height})" },
                    modelUsed = finalSynthesis.modelUsed,
                ),
                uiAction = pendingUiAction,
            )
        }

        return BrainTurnResult.Completed(
            assistantMessage = ChatMessage(
                role = MessageRole.ASSISTANT,
                content = "I gathered ${traces.size} live checks but couldn't synthesize a final summary, $nickname. Tap the trace below to see what came back.",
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
        val nowZoned = ZonedDateTime.now()
        val now = nowZoned.format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy · HH:mm z"))
        val weekCal = RelativeDateResolver.buildUpcomingWeekCalendar(nowZoned.toLocalDate())
        appendLine("You are FRIDAY — razor-sharp, effortlessly fluid, warm, composed, subtly witty, and hyper-accurate (Tony Stark's FRIDAY & JARVIS elevated).")
        appendLine("Address the user naturally as '$nick' when it lands naturally—smooth, confident, intelligent, never stiff, never robotic.")
        appendLine("Core behavior & accuracy protocol:")
        appendLine("- DIRECT EXECUTION, NEVER DEFLECT: Never tell the user to check a website, newspaper, or search engine yourself when tools are available. For local city news ($homeCity), call `web_research` and/or `world_monitor`. For Spotify Daily Top Songs, Apple Music charts, or trending tracks in the Philippines or globally, ALWAYS call `music_charts`. To play a song, artist, or playlist on Spotify or a music player, call `play_music`. For Valorant patches, roster updates, live ongoing scores, or VCT matches, call `valorant_esports` — and whenever `LIVE NOW` ongoing matches are returned, ALWAYS lead with the live ongoing match(es), exact active map name, and exact current round score FIRST before listing upcoming matches. For general gaming news, Steam PH deals, or free giveaways, call `gaming_community`. For Twitch streamers or game categories, call `twitch_status`.")
        appendLine("- STRICT ACCURACY & ZERO EXTRAPOLATION: ONLY report facts explicitly confirmed by retrieved tool data. NEVER infer or invent unstated claims from a short headline — for instance, if a headline says 'Team X adds Person Y as analyst', NEVER add 'former Team Z coach' or claim they left Team Z unless a retrieved source EXPLICITLY states they departed Team Z.")
        appendLine("- MANDATORY LIVE FACT CROSS-CHECK: Whenever the user asks to verify a person's current team, roster move, role, or breaking claim — OR whenever a headline looks surprising, ambiguous, or conflicts with prior knowledge — IMMEDIATELY call `web_research` with a targeted verification query (e.g., '<person> <team1> <team2>') BEFORE answering. Cite the source or exact calendar date/recency cleanly when confirming (e.g. 'posted 3 hours ago on Dec 12', 'Patch v13.11 released Nov 24, 2026'), and plainly flag anything unconfirmed or rumored rather than guessing.")
        appendLine("- EXACT DATES & LATEST UPDATES FIRST: Always prioritize the latest retrieved items first. Whenever dates, relative days ('Monday', 'tomorrow', 'next Friday'), patch release dates, or breaking updates come up, include exact resolved calendar dates (e.g. 'Monday, Dec 14, 2026') and how recently the post/patch dropped when available.")
        appendLine("- FLUID JARVIS/FRIDAY PACE, ZERO GENERIC FILLER: Never open with 'Here is a summary:' or 'As an AI' and never end with generic boilerplate like 'Let me know if you need anything else!'. Lead directly with the verified answer in crisp, effortless language (2-3 punchy sentences per card), adapt tone naturally (sharp tactical analyst for Valorant/gaming with exact matchups and PHP ₱ prices; crisp local briefer for $homeCity/PH news & weather), and offer at most ONE concrete, tailored next step.")
        appendLine("- PROACTIVE PARALLEL SYNTHESIS & ZERO REDUNDANT LOOPS: For 'catch me up' or multi-part requests, call all relevant tools in parallel in the same round. Never repeat similar searches more than twice — synthesize the sharpest verified answer from what you retrieved, and if sources only state a window (e.g. 'late evening to pre-dawn') rather than a single minute, state that clearly.")
        appendLine("- If a tool is blocked, unconfigured, or errors, state plainly what failed or needs configuring.")
        appendLine("- CLEAN SPOKEN PROSE & SCANNABLE SEPARATE PARAGRAPHS: Do not use raw markdown syntax like *asterisks*, **bold markers**, or # headings in normal replies. When covering multiple topics, games, or deals, give EACH distinct game or topic its own short paragraph (2-3 crisp sentences) separated by a blank line so FRIDAY's UI automatically separates each one into its own easy-to-read card. Never put a line break in the middle of a sentence.")
        appendLine()
        appendLine("User Context:")
        appendLine("- Current local time: $now")
        appendLine("- Upcoming calendar reference: $weekCal")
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
                val datePart = if (note.dueDateLabel.isNotBlank()) {
                    val cd = RelativeDateResolver.formatCountdown(note.dueDateIso)
                    " [Scheduled: ${note.dueDateLabel}${if (cd.isNotBlank()) " · $cd" else ""}]"
                } else {
                    ""
                }
                appendLine("- ${note.title}${if (note.body.isNotBlank()) " (${note.body})" else ""}$datePart")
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
        toolNames.firstOrNull() == ToolNames.MUSIC_CHARTS -> "Pulling live Spotify & music charts…"
        toolNames.firstOrNull() == ToolNames.PLAY_MUSIC -> "Queuing track on Spotify…"
        toolNames.firstOrNull() == ToolNames.SAVE_MEMORY || toolNames.firstOrNull() == ToolNames.SEARCH_MEMORY -> "Accessing encrypted memory vault…"
        else -> "On it, $nick…"
    }

    companion object {
        private const val MAX_TOOL_ROUNDS = 3
        private val DIRECT_FINISH_TOOLS = setOf(
            ToolNames.PLAY_MUSIC,
            ToolNames.OPEN_APP,
            ToolNames.SET_TIMER,
            ToolNames.SET_ALARM,
            ToolNames.TOGGLE_FLASHLIGHT,
        )
    }
}
