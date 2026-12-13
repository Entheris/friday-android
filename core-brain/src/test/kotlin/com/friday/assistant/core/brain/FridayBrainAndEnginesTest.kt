package com.friday.assistant.core.brain

import com.friday.assistant.core.common.AiProviderType
import com.friday.assistant.core.common.AssistantSettings
import com.friday.assistant.core.common.AudioClip
import com.friday.assistant.core.common.ChatMessage
import com.friday.assistant.core.common.DeviceCapabilities
import com.friday.assistant.core.common.MessageRole
import com.friday.assistant.core.tools.ToolExecutionResult
import com.friday.assistant.core.tools.ToolNames
import com.friday.assistant.core.tools.ToolParameter
import com.friday.assistant.core.tools.ToolRegistry
import com.friday.assistant.core.tools.ToolRiskLevel
import com.friday.assistant.core.tools.ToolSpec
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FridayBrainAndEnginesTest {

    @Test
    fun `unconfigured gemini engine reports honest guidance without fabricating answers`() = runTest {
        val registry = ToolRegistry()
        val gemini = GeminiReasoningEngine(apiKeyProvider = { null }, modelProvider = { "gemini-4-hydrogen" })
        val openAi = OpenAiCompatibleReasoningEngine(apiKeyProvider = { null }, baseUrlProvider = { "" }, modelProvider = { "" })
        val brain = FridayBrain(registry, geminiEngine = gemini, openAiEngine = openAi)

        val result = brain.handleUserTurn(
            userPrompt = "Summarize the history of Roman architecture",
            history = emptyList(),
            memoryFacts = emptyList(),
            settings = AssistantSettings(providerType = AiProviderType.GEMINI),
            capabilities = DeviceCapabilities.genericFallback(),
        )

        assertTrue(result is BrainTurnResult.Completed)
        val msg = (result as BrainTurnResult.Completed).assistantMessage
        assertTrue(msg.content.contains("Gemini API key is not configured", ignoreCase = true))
        assertEquals("unconfigured", msg.modelUsed)
    }

    @Test
    fun `gemini engine executes multi-step tool call loop via MockWebServer`() = runTest {
        val server = MockWebServer()
        // Round 1: model requests device_status tool WITH a Gemini 3/4 thoughtSignature
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "candidates": [{
                    "content": {
                      "role": "model",
                      "parts": [{
                        "functionCall": {
                          "name": "device_status",
                          "args": {}
                        },
                        "thoughtSignature": "sig_test_abc123"
                      }]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        // Round 2: model produces final grounded answer
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "candidates": [{
                    "content": {
                      "role": "model",
                      "parts": [{
                        "text": "Battery is at 88% and you're on Wi-Fi, boss."
                      }]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        server.start()

        try {
            val registry = ToolRegistry()
            registry.register(
                ToolSpec(
                    name = ToolNames.DEVICE_STATUS,
                    displayName = "Device Status",
                    description = "Returns device status",
                    category = "Device",
                    riskLevel = ToolRiskLevel.READ_ONLY,
                ),
            ) { ToolExecutionResult.Success("Battery: 88%, Network: Wi-Fi") }

            val gemini = GeminiReasoningEngine(
                apiKeyProvider = { "test-secret-key" },
                modelProvider = { "gemini-4-hydrogen" },
                baseUrl = server.url("/").toString(),
            )
            val brain = FridayBrain(
                toolRegistry = registry,
                geminiEngine = gemini,
                openAiEngine = OfflineLocalReasoningEngine(),
            )

            val result = brain.handleUserTurn(
                userPrompt = "How is my phone doing right now?",
                history = emptyList(),
                memoryFacts = emptyList(),
                settings = AssistantSettings(providerType = AiProviderType.GEMINI),
                capabilities = DeviceCapabilities.genericFallback(),
            )

            assertTrue(result is BrainTurnResult.Completed)
            val completed = result as BrainTurnResult.Completed
            assertTrue(completed.assistantMessage.content.contains("88%"))
            assertEquals(1, completed.assistantMessage.toolTrace.size)
            assertEquals("OK", completed.assistantMessage.toolTrace.single().status)

            val firstReq = server.takeRequest()
            assertEquals("test-secret-key", firstReq.getHeader("x-goog-api-key"))
            val secondReq = server.takeRequest()
            val secondBody = secondReq.body.readUtf8()
            assertTrue("Round 2 must preserve thoughtSignature verbatim: $secondBody", secondBody.contains("sig_test_abc123"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `consequential tool call pauses for user confirmation and respects denial`() = runTest {
        var smsCalled = false
        val registry = ToolRegistry()
        registry.register(
            ToolSpec(
                name = ToolNames.DRAFT_SMS,
                displayName = "Draft SMS",
                description = "Drafts SMS",
                category = "Communication",
                riskLevel = ToolRiskLevel.CONSEQUENTIAL_CONFIRM,
                parameters = listOf(
                    ToolParameter("recipient", "string", "Phone", required = true),
                    ToolParameter("message", "string", "Text", required = true),
                ),
            ),
        ) {
            smsCalled = true
            ToolExecutionResult.Success("Opened SMS draft")
        }

        val fakeEngine = object : ReasoningEngine {
            override val providerName = "FakeLLM"
            override suspend fun generate(request: ReasoningRequest): EngineResponse {
                return if (request.priorToolRounds.isEmpty()) {
                    EngineResponse.ToolCalls(
                        calls = listOf(
                            ToolCallRequest("c1", ToolNames.DRAFT_SMS, mapOf("recipient" to "5551234", "message" to "On my way")),
                        ),
                        modelUsed = "fake",
                    )
                } else {
                    EngineResponse.FinalText("Done.", "fake")
                }
            }

            override suspend fun testConnection() = Result.success("ok")
            override suspend fun listAvailableModels() = Result.success(emptyList<String>())
        }

        val brain = FridayBrain(registry, geminiEngine = fakeEngine, openAiEngine = fakeEngine)
        val settings = AssistantSettings(providerType = AiProviderType.GEMINI)
        val caps = DeviceCapabilities.genericFallback()

        val paused = brain.handleUserTurn("Text 5551234 that I'm on my way", emptyList(), emptyList(), settings, caps)
        assertTrue(paused is BrainTurnResult.AwaitingConfirmation)
        assertFalse(smsCalled)

        val awaiting = paused as BrainTurnResult.AwaitingConfirmation
        val denied = brain.resolveConfirmation(
            session = awaiting.pendingSession,
            approved = false,
            confirmationId = awaiting.confirmationRequest.id,
            history = emptyList(),
            memoryFacts = emptyList(),
            settings = settings,
            capabilities = caps,
        )
        assertTrue(denied is BrainTurnResult.Completed)
        assertFalse(smsCalled)
        assertTrue((denied as BrainTurnResult.Completed).assistantMessage.content.contains("cancelled", ignoreCase = true))
    }

    @Test
    fun `gemini engine attaches owner-verified audio wav inline_data`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "candidates": [{
                    "content": {
                      "role": "model",
                      "parts": [{ "text": "Loud and clear, boss." }]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val gemini = GeminiReasoningEngine(
                apiKeyProvider = { "test-key" },
                modelProvider = { "gemini-4-hydrogen" },
                baseUrl = server.url("/").toString(),
            )
            val brain = FridayBrain(ToolRegistry(), geminiEngine = gemini, openAiEngine = OfflineLocalReasoningEngine())
            val res = brain.handleUserTurn(
                userPrompt = "Respond to owner voice",
                history = emptyList(),
                memoryFacts = emptyList(),
                settings = AssistantSettings(providerType = AiProviderType.GEMINI),
                capabilities = DeviceCapabilities.genericFallback(),
                audioClip = AudioClip(wavBytes = "RIFFtestWAVE".toByteArray(), durationMs = 1200L, ownerScore = 0.91f),
            )
            assertTrue(res is BrainTurnResult.Completed)
            val body = server.takeRequest().body.readUtf8()
            assertTrue(body.contains("\"mime_type\":\"audio/wav\""))
            assertTrue((res as BrainTurnResult.Completed).assistantMessage.content.contains("Loud and clear"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `gemini engine filters non-chat models normalizes history and auto-recovers on 404`() = runTest {
        // 1. Model filtering & ranking
        val filtered = GeminiReasoningEngine.filterAndRankChatModels(
            listOf(
                "models/gemini-1.5-pro",
                "models/text-embedding-004",
                "models/gemma-3-27b-it",
                "models/gemini-2.5-flash-image",
                "models/gemini-2.5-flash-lite",
                "models/gemini-2.5-flash",
                "models/gemini-3.5-flash-lite",
                "models/gemini-3.8-flash",
                "models/gemini-4-hydrogen",
            ),
        )
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-2.5-flash", "gemini-4-hydrogen"), filtered)

        // 2. History alternation drops error bubbles & trailing user message
        val normalized = GeminiReasoningEngine.normalizeAlternatingHistory(
            listOf(
                ChatMessage(role = MessageRole.ASSISTANT, content = "leading model"),
                ChatMessage(role = MessageRole.USER, content = "hi"),
                ChatMessage(role = MessageRole.ASSISTANT, content = "API failed", isError = true),
                ChatMessage(role = MessageRole.USER, content = "try again"),
                ChatMessage(role = MessageRole.ASSISTANT, content = "hello!"),
                ChatMessage(role = MessageRole.USER, content = "dangling user"),
            ),
        )
        assertEquals(2, normalized.size)
        assertEquals("user", normalized[0].first)
        assertEquals("model", normalized[1].first)

        // 3. Auto-fallback on 404 NOT_FOUND
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"message":"models/bad-model is not found"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "models": [
                    {"name": "models/gemini-2.5-flash-image", "supportedGenerationMethods": ["generateContent"]},
                    {"name": "models/gemini-3.8-flash", "supportedGenerationMethods": ["generateContent"]}
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"candidates":[{"content":{"role":"model","parts":[{"text":"Recovered cleanly."}]}}]}""",
            ),
        )
        server.start()
        try {
            var selectedModel: String? = null
            val gemini = GeminiReasoningEngine(
                apiKeyProvider = { "test-key" },
                modelProvider = { "bad-model" },
                baseUrl = server.url("/").toString(),
                onModelAutoSelected = { selectedModel = it },
            )
            val brain = FridayBrain(ToolRegistry(), geminiEngine = gemini, openAiEngine = OfflineLocalReasoningEngine())
            val res = brain.handleUserTurn(
                userPrompt = "Hello",
                history = emptyList(),
                memoryFacts = emptyList(),
                settings = AssistantSettings(providerType = AiProviderType.GEMINI, geminiModel = "bad-model"),
                capabilities = DeviceCapabilities.genericFallback(),
            )
            assertTrue(res is BrainTurnResult.Completed)
            assertEquals("gemini-3.8-flash", selectedModel)
            assertEquals("Recovered cleanly.", (res as BrainTurnResult.Completed).assistantMessage.content)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `gemini engine fails over automatically on 503 high demand`() = runTest {
        val server = MockWebServer()
        // Attempt 1 on primary model returns 503 high demand
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"This model is currently experiencing high demand."}}"""))
        // Model discovery returns a fast Flash model
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"models":[{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]}]}""",
            ),
        )
        // Failover attempt succeeds!
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"candidates":[{"content":{"role":"model","parts":[{"text":"Online on Flash fallback, boss."}]}}]}""",
            ),
        )
        server.start()
        try {
            val gemini = GeminiReasoningEngine(
                apiKeyProvider = { "test-key" },
                modelProvider = { "gemini-4-hydrogen" },
                baseUrl = server.url("/").toString(),
            )
            val brain = FridayBrain(ToolRegistry(), geminiEngine = gemini, openAiEngine = OfflineLocalReasoningEngine())
            val res = brain.handleUserTurn(
                userPrompt = "Are you online?",
                history = emptyList(),
                memoryFacts = emptyList(),
                settings = AssistantSettings(providerType = AiProviderType.GEMINI, geminiModel = "gemini-4-hydrogen"),
                capabilities = DeviceCapabilities.genericFallback(),
            )
            assertTrue(res is BrainTurnResult.Completed)
            val completed = res as BrainTurnResult.Completed
            assertEquals("Online on Flash fallback, boss.", completed.assistantMessage.content)
            assertEquals("gemini/gemini-2.5-flash", completed.assistantMessage.modelUsed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `openai compatible engine executes tool loop, normalizes base url, and retries without tools on 400`() = runTest {
        assertEquals("https://api.openai.com/v1", OpenAiCompatibleReasoningEngine.normalizeBaseUrl("https://api.openai.com/"))
        assertEquals("https://openrouter.ai/api/v1", OpenAiCompatibleReasoningEngine.normalizeBaseUrl("https://openrouter.ai/api"))

        val server = MockWebServer()
        // Round 1: tool call request
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [{
                    "message": {
                      "role": "assistant",
                      "content": null,
                      "tool_calls": [{
                        "id": "call_1",
                        "type": "function",
                        "function": { "name": "device_status", "arguments": "{}" }
                      }]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        // Round 2: final answer
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"All systems green, boss."}}]}""",
            ),
        )
        // Turn 2: model rejects tools with 400 -> automatic fallback without tools
        server.enqueue(
            MockResponse().setResponseCode(400).setBody(
                """{"error":{"message":"This model does not support tools"}}""",
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"Plain chat fallback succeeded."}}]}""",
            ),
        )
        server.start()
        try {
            val registry = ToolRegistry()
            registry.register(
                ToolSpec(
                    name = ToolNames.DEVICE_STATUS,
                    displayName = "Device Status",
                    description = "Returns status",
                    category = "Device",
                    riskLevel = ToolRiskLevel.READ_ONLY,
                ),
            ) { ToolExecutionResult.Success("Battery 95%") }

            val openAi = OpenAiCompatibleReasoningEngine(
                apiKeyProvider = { "sk-compat" },
                baseUrlProvider = { server.url("/v1").toString() },
                modelProvider = { "gpt-4o-mini" },
            )
            val brain = FridayBrain(registry, geminiEngine = OfflineLocalReasoningEngine(), openAiEngine = openAi)
            val settings = AssistantSettings(providerType = AiProviderType.OPENAI_COMPATIBLE)

            val res1 = brain.handleUserTurn("Check system status", emptyList(), emptyList(), settings, DeviceCapabilities.genericFallback())
            assertTrue(res1 is BrainTurnResult.Completed)
            assertEquals("All systems green, boss.", (res1 as BrainTurnResult.Completed).assistantMessage.content)
            assertEquals(1, res1.assistantMessage.toolTrace.size)

            val res2 = brain.handleUserTurn("Say hello", emptyList(), emptyList(), settings, DeviceCapabilities.genericFallback())
            assertTrue(res2 is BrainTurnResult.Completed)
            assertEquals("Plain chat fallback succeeded.", (res2 as BrainTurnResult.Completed).assistantMessage.content)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `friday brain builds tailored greeting and injects home city, notes, memory, and weather into system prompt`() {
        val brain = FridayBrain(ToolRegistry(), geminiEngine = OfflineLocalReasoningEngine(), openAiEngine = OfflineLocalReasoningEngine())
        val settings = AssistantSettings(userNickname = "boss", defaultCity = "Bacolod City")

        val lateGreeting = brain.buildGreeting(settings, hourOfDay = 2, weatherBrief = "27° and clear", openNotesCount = 2)
        assertTrue(lateGreeting.contains("Bacolod City is 27° and clear"))
        assertTrue(lateGreeting.contains("2 open notes"))

        val prompt = brain.buildSystemPrompt(
            settings = settings,
            capabilities = DeviceCapabilities.genericFallback(),
            memoryFacts = listOf(com.friday.assistant.core.common.MemoryFact(key = "favorite_team", value = "Paper Rex")),
            activeNotes = listOf(
                com.friday.assistant.core.common.NoteItem(title = "Buy coffee beans", isDone = false),
                com.friday.assistant.core.common.NoteItem(title = "Completed item", isDone = true),
            ),
            cachedWeatherBrief = "27°C, Partly cloudy",
        )
        assertTrue(prompt.contains("Home city: Bacolod City"))
        assertTrue(prompt.contains("27°C, Partly cloudy"))
        assertTrue(prompt.contains("favorite_team: Paper Rex"))
        assertTrue(prompt.contains("Buy coffee beans"))
        assertFalse(prompt.contains("Completed item"))
        assertTrue(prompt.contains("ZERO EXTRAPOLATION"))
        assertTrue(prompt.contains("MANDATORY LIVE FACT CROSS-CHECK"))
    }

    @Test
    fun `gemini engine caps thinkingBudget on 2-5-flash and retries cleanly if rejected, while brain runs multi-tools in parallel`() = runTest {
        val server = MockWebServer()
        // Round 1: server rejects thinkingConfig with 400 -> engine retries cleanly without it -> returns 2 tool calls
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unknown field thinkingConfig"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "candidates": [{
                    "content": {
                      "role": "model",
                      "parts": [
                        { "functionCall": { "name": "device_status", "args": {} } },
                        { "functionCall": { "name": "list_notes", "args": {} } }
                      ]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        // Round 2: final synthesized answer
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"candidates":[{"content":{"role":"model","parts":[{"text":"Verified both checks in parallel, boss."}]}}]}""",
            ),
        )
        server.start()
        try {
            val registry = ToolRegistry()
            registry.register(
                ToolSpec(ToolNames.DEVICE_STATUS, "Status", "Status", "Device", ToolRiskLevel.READ_ONLY),
            ) { ToolExecutionResult.Success("Battery 90%") }
            registry.register(
                ToolSpec(ToolNames.LIST_NOTES, "Notes", "Notes", "Notes", ToolRiskLevel.READ_ONLY),
            ) { ToolExecutionResult.Success("1 open note") }

            val gemini = GeminiReasoningEngine(
                apiKeyProvider = { "test-key" },
                modelProvider = { "gemini-2.5-flash" },
                baseUrl = server.url("/").toString(),
            )
            val brain = FridayBrain(registry, geminiEngine = gemini, openAiEngine = OfflineLocalReasoningEngine())
            val res = brain.handleUserTurn(
                userPrompt = "Check both status and notes",
                history = emptyList(),
                memoryFacts = emptyList(),
                settings = AssistantSettings(providerType = AiProviderType.GEMINI, geminiModel = "gemini-2.5-flash"),
                capabilities = DeviceCapabilities.genericFallback(),
            )
            assertTrue(res is BrainTurnResult.Completed)
            val msg = (res as BrainTurnResult.Completed).assistantMessage
            assertEquals("Verified both checks in parallel, boss.", msg.content)
            assertEquals(2, msg.toolTrace.size)

            val firstReqBody = server.takeRequest().body.readUtf8()
            assertTrue("2.5-flash round 1 should send low-latency thinkingBudget=0", firstReqBody.contains("\"thinkingBudget\":0"))
            val retryReqBody = server.takeRequest().body.readUtf8()
            assertFalse("400 retry must omit thinkingConfig", retryReqBody.contains("thinkingConfig"))
            val round2ReqBody = server.takeRequest().body.readUtf8()
            assertFalse("Subsequent round must remember thinkingConfig rejection", round2ReqBody.contains("thinkingConfig"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `gemini transcribeAudio uses zero thinkingBudget, omits tools, and fails over on 503`() = runTest {
        val server = MockWebServer()
        // First call returns 503 -> failover succeeds with crisp verbatim transcript
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"overloaded"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"candidates":[{"content":{"role":"model","parts":[{"text":"Open Spotify please"}]}}]}""",
            ),
        )
        // Second call returns [UNINTELLIGIBLE] -> clean empty string
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"candidates":[{"content":{"role":"model","parts":[{"text":"[UNINTELLIGIBLE]"}]}}]}""",
            ),
        )
        server.start()
        try {
            val gemini = GeminiReasoningEngine(
                apiKeyProvider = { "test-key" },
                modelProvider = { "gemini-2.5-flash" },
                baseUrl = server.url("/").toString(),
            )
            val fakeWav = ByteArray(64) { 1 }
            val res = gemini.transcribeAudio(fakeWav)
            assertTrue("Expected ASR failover success: ${res.exceptionOrNull()}", res.isSuccess)
            assertEquals("Open Spotify please", res.getOrThrow())

            val firstReq = server.takeRequest().body.readUtf8()
            assertTrue("ASR must disable thinkingBudget for fast turnaround", firstReq.contains("\"thinkingBudget\":0"))
            assertFalse("ASR must NOT send heavy tool declarations", firstReq.contains("function_declarations"))
            server.takeRequest() // failover call

            val emptyRes = gemini.transcribeAudio(fakeWav)
            assertTrue(emptyRes.isSuccess)
            assertEquals("", emptyRes.getOrThrow())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `friday brain runs guaranteed tool-free synthesis pass instead of failing when max tool rounds are reached`() = runTest {
        val registry = ToolRegistry()
        registry.register(
            ToolSpec(
                name = ToolNames.WEB_RESEARCH,
                displayName = "Web",
                description = "Search web",
                category = "Integrations",
                riskLevel = ToolRiskLevel.READ_ONLY,
                parameters = listOf(ToolParameter("query_or_url", "string", "query", required = true)),
            ),
        ) { args ->
            ToolExecutionResult.Success("Geminids peak on Monday night Dec 14, 2026 around 10 PM – 4 AM PHT.")
        }

        val loopingEngine = object : ReasoningEngine {
            override val providerName = "LoopingLLM"
            override suspend fun generate(request: ReasoningRequest): EngineResponse {
                // Keep requesting web_research as long as tools are offered; once tool-free synthesis runs, answer cleanly!
                val hasTools = request.toolRegistry.listEnabledSpecs(request.policyContext).isNotEmpty()
                return if (hasTools) {
                    EngineResponse.ToolCalls(
                        calls = listOf(ToolCallRequest("id", ToolNames.WEB_RESEARCH, mapOf("query_or_url" to "geminids peak time"))),
                        modelUsed = "loop-test",
                    )
                } else {
                    assertTrue(
                        "Tool-free synthesis pass MUST omit priorToolRounds so Gemini never returns HTTP 400",
                        request.priorToolRounds.isEmpty(),
                    )
                    assertTrue(
                        "Synthesis prompt must carry retrieved evidence",
                        request.userPrompt.contains("Geminids peak"),
                    )
                    EngineResponse.FinalText(
                        text = "The Geminids peak between 10:00 PM Monday and 4:00 AM Tuesday PHT, sir.",
                        modelUsed = "loop-test-synthesis",
                    )
                }
            }
            override suspend fun testConnection() = Result.success("ok")
            override suspend fun listAvailableModels() = Result.success(emptyList<String>())
        }

        val brain = FridayBrain(registry, geminiEngine = loopingEngine, openAiEngine = loopingEngine)
        val result = brain.handleUserTurn(
            userPrompt = "I need a specific time",
            history = emptyList(),
            memoryFacts = emptyList(),
            settings = AssistantSettings(providerType = AiProviderType.GEMINI),
            capabilities = DeviceCapabilities.genericFallback(),
        )
        assertTrue(result is BrainTurnResult.Completed)
        val msg = (result as BrainTurnResult.Completed).assistantMessage
        assertFalse("Must NOT return an error card after synthesis pass", msg.isError)
        assertTrue("Expected synthesized peak time answer: ${msg.content}", msg.content.contains("10:00 PM"))
        assertEquals(3, msg.toolTrace.size)
    }

    @Test
    fun `friday brain fast-finishes single direct action tool without redundant second LLM round-trip`() = runTest {
        val registry = ToolRegistry()
        registry.register(
            ToolSpec(
                name = ToolNames.PLAY_MUSIC,
                displayName = "Play Music",
                description = "Play song",
                category = "Device",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(ToolParameter("query", "string", "song", required = true)),
            ),
        ) { args ->
            ToolExecutionResult.Success("Now playing \"${args["query"]}\" on Spotify.")
        }

        var llmCallCount = 0
        val countingEngine = object : ReasoningEngine {
            override val providerName = "CountingLLM"
            override suspend fun generate(request: ReasoningRequest): EngineResponse {
                llmCallCount++
                return EngineResponse.ToolCalls(
                    calls = listOf(ToolCallRequest("c1", ToolNames.PLAY_MUSIC, mapOf("query" to "Mr. Loverman"))),
                    modelUsed = "gemini/gemini-2.5-flash",
                )
            }
            override suspend fun testConnection() = Result.success("ok")
            override suspend fun listAvailableModels() = Result.success(emptyList<String>())
        }

        val brain = FridayBrain(registry, geminiEngine = countingEngine, openAiEngine = countingEngine)
        // Indirect phrasing that goes to LLM -> calls play_music -> must finish in 1 LLM call, NOT 2!
        val result = brain.handleUserTurn(
            userPrompt = "I'm feeling nostalgic tonight, queue something like Mr Loverman",
            history = emptyList(),
            memoryFacts = emptyList(),
            settings = AssistantSettings(providerType = AiProviderType.GEMINI),
            capabilities = DeviceCapabilities.genericFallback(),
        )
        assertTrue(result is BrainTurnResult.Completed)
        val msg = (result as BrainTurnResult.Completed).assistantMessage
        assertEquals("Direct device action must finish in 1 LLM round-trip", 1, llmCallCount)
        assertTrue(msg.content.contains("Mr. Loverman"))
    }

    @Test
    fun `buildGreeting displays live detected location city when weatherCity is provided`() {
        val brain = FridayBrain(
            toolRegistry = ToolRegistry(),
            geminiEngine = OfflineLocalReasoningEngine(),
            openAiEngine = OfflineLocalReasoningEngine(),
        )
        val settings = AssistantSettings(userNickname = "boss", defaultCity = "Bacolod City")
        val withDetected = brain.buildGreeting(
            settings = settings,
            hourOfDay = 9,
            weatherBrief = "30° and partly cloudy",
            weatherCity = "Makati, Metro Manila, Philippines",
        )
        assertTrue(withDetected.contains("Makati is 30° and partly cloudy."))

        val fallback = brain.buildGreeting(
            settings = settings,
            hourOfDay = 9,
            weatherBrief = "28° and clear sky",
            weatherCity = null,
        )
        assertTrue(fallback.contains("Bacolod City is 28° and clear sky."))
    }
}
