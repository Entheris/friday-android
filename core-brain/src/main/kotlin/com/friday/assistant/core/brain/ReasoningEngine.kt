package com.friday.assistant.core.brain

import com.friday.assistant.core.common.AudioClip
import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.VisualFrame
import com.friday.assistant.core.tools.PolicyContext
import com.friday.assistant.core.tools.ToolRegistry

data class ToolCallRequest(
    val id: String,
    val name: String,
    val arguments: Map<String, String>,
    /** Preserves Gemini 3/4 `thoughtSignature` (or raw part metadata) required on tool-call replay. */
    val thoughtSignature: String? = null,
)

data class ToolCallOutcome(
    val callId: String,
    val toolName: String,
    val outputText: String,
    val isError: Boolean = false,
)

data class ToolRoundRecord(
    val calls: List<ToolCallRequest>,
    val outcomes: List<ToolCallOutcome>,
    /** Exact raw JSON of the model's `parts` array from the tool-call response (preserves thought parts & signatures). */
    val rawModelPartsJson: String? = null,
)

data class ReasoningRequest(
    val systemPrompt: String,
    val history: List<ChatMessage>,
    val userPrompt: String,
    val visualFrame: VisualFrame? = null,
    val audioClip: AudioClip? = null,
    val priorToolRounds: List<ToolRoundRecord> = emptyList(),
    val toolRegistry: ToolRegistry,
    val policyContext: PolicyContext,
)

sealed class EngineResponse {
    data class FinalText(
        val text: String,
        val modelUsed: String,
    ) : EngineResponse()

    data class ToolCalls(
        val calls: List<ToolCallRequest>,
        val interimText: String? = null,
        val modelUsed: String,
        val rawModelPartsJson: String? = null,
    ) : EngineResponse()

    data class NotConfigured(val reason: String) : EngineResponse()

    data class Failure(val errorMessage: String) : EngineResponse()
}

interface ReasoningEngine {
    val providerName: String
    suspend fun generate(request: ReasoningRequest): EngineResponse
    suspend fun testConnection(): Result<String>
    suspend fun listAvailableModels(): Result<List<String>>
}
