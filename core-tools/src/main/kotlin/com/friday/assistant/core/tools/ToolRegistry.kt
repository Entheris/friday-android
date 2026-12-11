package com.friday.assistant.core.tools

import com.friday.assistant.core.common.CapabilityKey
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ToolParameter(
    val name: String,
    val type: String = "string",
    val description: String,
    val required: Boolean = false,
)

data class ToolSpec(
    val name: String,
    val displayName: String,
    val description: String,
    val category: String,
    val riskLevel: ToolRiskLevel,
    val optInKey: String? = null,
    val requiredCapability: CapabilityKey? = null,
    val parameters: List<ToolParameter> = emptyList(),
    val requiresExplicitConfirmationIf: ((Map<String, String>) -> Boolean)? = null,
    val confirmationSummaryBuilder: (Map<String, String>) -> String = { args ->
        "Run $displayName with ${if (args.isEmpty()) "no parameters" else args.entries.joinToString { "${it.key}=${it.value}" }}"
    },
)

sealed class ToolExecutionResult {
    data class Success(
        val summary: String,
        val structuredData: Map<String, String> = emptyMap(),
        val uiAction: String? = null,
    ) : ToolExecutionResult()

    data class ConfirmationRequired(val request: ConfirmationRequest) : ToolExecutionResult()

    data class Blocked(val reason: String) : ToolExecutionResult()

    data class Failure(val errorMessage: String) : ToolExecutionResult()
}

fun interface ToolHandler {
    suspend fun execute(args: Map<String, String>): ToolExecutionResult
}

data class RegisteredTool(
    val spec: ToolSpec,
    val handler: ToolHandler,
)

class ToolRegistry(
    private val securityPolicy: SecurityPolicy = SecurityPolicy(),
) {
    private val tools = LinkedHashMap<String, RegisteredTool>()

    @Synchronized
    fun register(spec: ToolSpec, handler: ToolHandler) {
        tools[spec.name] = RegisteredTool(spec, handler)
    }

    @Synchronized
    fun unregister(name: String) {
        tools.remove(name)
    }

    @Synchronized
    fun getSpec(name: String): ToolSpec? = tools[name]?.spec

    @Synchronized
    fun listSpecs(): List<ToolSpec> = tools.values.map { it.spec }

    @Synchronized
    fun listEnabledSpecs(context: PolicyContext): List<ToolSpec> =
        tools.values.map { it.spec }.filter { spec ->
            val capOk = spec.requiredCapability == null || context.capabilities.isAvailable(spec.requiredCapability)
            val optInOk = spec.optInKey == null || context.optInFlags[spec.optInKey] == true
            capOk && optInOk
        }

    suspend fun invoke(
        toolName: String,
        args: Map<String, String>,
        context: PolicyContext,
    ): ToolExecutionResult {
        val registered = synchronized(this) { tools[toolName] }
            ?: return ToolExecutionResult.Failure("Unknown tool '$toolName'.")

        return when (val decision = securityPolicy.evaluate(registered.spec, args, context)) {
            is PolicyDecision.Blocked -> ToolExecutionResult.Blocked(decision.reason)
            is PolicyDecision.NeedsConfirmation -> ToolExecutionResult.ConfirmationRequired(decision.request)
            PolicyDecision.Allowed -> {
                try {
                    registered.handler.execute(args)
                } catch (t: Throwable) {
                    ToolExecutionResult.Failure("Tool '$toolName' failed: ${t.message ?: t::class.simpleName}")
                }
            }
        }
    }

    /** Export tool definitions in Gemini `functionDeclarations` format. */
    fun toGeminiFunctionDeclarations(context: PolicyContext): JsonArray = buildJsonArray {
        listEnabledSpecs(context).forEach { spec ->
            add(
                buildJsonObject {
                    put("name", spec.name)
                    put("description", spec.description)
                    // Gemini REST API rejects OBJECT schemas with empty `properties: {}` (HTTP 400 INVALID_ARGUMENT).
                    // Omit `parameters` completely for parameterless tools.
                    if (spec.parameters.isNotEmpty()) {
                        put(
                            "parameters",
                            buildJsonObject {
                                put("type", "OBJECT")
                                put(
                                    "properties",
                                    buildJsonObject {
                                        spec.parameters.forEach { param ->
                                            put(
                                                param.name,
                                                buildJsonObject {
                                                    put("type", param.type.uppercase())
                                                    put("description", param.description)
                                                },
                                            )
                                        }
                                    },
                                )
                                val requiredParams = spec.parameters.filter { it.required }
                                if (requiredParams.isNotEmpty()) {
                                    put(
                                        "required",
                                        buildJsonArray {
                                            requiredParams.forEach { add(JsonPrimitive(it.name)) }
                                        },
                                    )
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    /** Export tool definitions in OpenAI `tools` format. */
    fun toOpenAiTools(context: PolicyContext): JsonArray = buildJsonArray {
        listEnabledSpecs(context).forEach { spec ->
            add(
                buildJsonObject {
                    put("type", "function")
                    put(
                        "function",
                        buildJsonObject {
                            put("name", spec.name)
                            put("description", spec.description)
                            put(
                                "parameters",
                                buildJsonObject {
                                    put("type", "object")
                                    put(
                                        "properties",
                                        buildJsonObject {
                                            spec.parameters.forEach { param ->
                                                put(
                                                    param.name,
                                                    buildJsonObject {
                                                        put("type", param.type.lowercase())
                                                        put("description", param.description)
                                                    },
                                                )
                                            }
                                        },
                                    )
                                    val requiredParams = spec.parameters.filter { it.required }
                                    if (requiredParams.isNotEmpty()) {
                                        put(
                                            "required",
                                            buildJsonArray {
                                                requiredParams.forEach { add(JsonPrimitive(it.name)) }
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                },
            )
        }
    }
}
