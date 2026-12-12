package com.friday.assistant.core.tools

import com.friday.assistant.core.common.CapabilityKey
import com.friday.assistant.core.common.DeviceCapabilities
import com.friday.assistant.core.common.OptInKeys
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityPolicyAndParserTest {

    @Test
    fun `security policy blocks opted-out network tools and missing hardware`() = runTest {
        val registry = ToolRegistry(SecurityPolicy())
        registry.register(
            ToolSpec(
                name = ToolNames.GET_WEATHER,
                displayName = "Weather",
                description = "Weather",
                category = "Integrations",
                riskLevel = ToolRiskLevel.EXTERNAL_NETWORK,
                optInKey = OptInKeys.WEATHER,
            ),
        ) { ToolExecutionResult.Success("Sunny") }

        registry.register(
            ToolSpec(
                name = ToolNames.TOGGLE_FLASHLIGHT,
                displayName = "Flashlight",
                description = "Torch",
                category = "Device",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                requiredCapability = CapabilityKey.FLASHLIGHT,
            ),
        ) { ToolExecutionResult.Success("On") }

        val noFlashCaps = DeviceCapabilities.genericFallback().copy(hasFlashlight = false)
        val ctx = PolicyContext(optInFlags = mapOf(OptInKeys.WEATHER to false), capabilities = noFlashCaps)

        val weatherResult = registry.invoke(ToolNames.GET_WEATHER, emptyMap(), ctx)
        assertTrue(weatherResult is ToolExecutionResult.Blocked)

        val flashResult = registry.invoke(ToolNames.TOGGLE_FLASHLIGHT, emptyMap(), ctx)
        assertTrue(flashResult is ToolExecutionResult.Blocked)
    }

    @Test
    fun `security policy requires confirmation for consequential actions`() = runTest {
        var executed = false
        val registry = ToolRegistry(SecurityPolicy())
        registry.register(
            ToolSpec(
                name = ToolNames.WIPE_MEMORY,
                displayName = "Wipe Memory",
                description = "Wipes memory",
                category = "Memory",
                riskLevel = ToolRiskLevel.CONSEQUENTIAL_CONFIRM,
            ),
        ) {
            executed = true
            ToolExecutionResult.Success("Wiped")
        }

        val caps = DeviceCapabilities.genericFallback()
        val unapproved = registry.invoke(ToolNames.WIPE_MEMORY, emptyMap(), PolicyContext(emptyMap(), caps))
        assertTrue(unapproved is ToolExecutionResult.ConfirmationRequired)
        assertTrue(!executed)

        val req = (unapproved as ToolExecutionResult.ConfirmationRequired).request
        val approved = registry.invoke(
            ToolNames.WIPE_MEMORY,
            emptyMap(),
            PolicyContext(emptyMap(), caps, approvedConfirmationId = req.id, approvedToolName = req.toolName),
        )
        assertTrue(approved is ToolExecutionResult.Success)
        assertTrue(executed)
    }

    @Test
    fun `local intent parser matches unambiguous commands and ignores open questions`() {
        val parser = LocalIntentParser()

        val timer = parser.parse("Set a timer for 5 minutes")
        assertNotNull(timer)
        assertEquals(ToolNames.SET_TIMER, timer?.toolName)
        assertEquals("300", timer?.arguments?.get("seconds"))

        val alarm = parser.parse("Wake me up at 7:30 am")
        assertEquals(ToolNames.SET_ALARM, alarm?.toolName)
        assertEquals("7", alarm?.arguments?.get("hour"))
        assertEquals("30", alarm?.arguments?.get("minute"))

        val remember = parser.parse("Remember that my favorite coffee is oat latte")
        assertEquals(ToolNames.SAVE_MEMORY, remember?.toolName)
        assertEquals("my favorite coffee", remember?.arguments?.get("key"))
        assertEquals("oat latte", remember?.arguments?.get("value"))

        val world = parser.parse("I want to understand what's happening around the world")
        assertEquals(ToolNames.WORLD_MONITOR, world?.toolName)

        // Open-ended reasoning must NOT be hijacked by regex
        assertNull(parser.parse("Explain quantum entanglement like I'm a software engineer"))
    }

    @Test
    fun `safe math evaluator handles precedence and rejects divide by zero`() {
        assertEquals(35.0, SafeMathEvaluator.evaluate("(5 + 2) * 5").getOrThrow(), 0.0001)
        assertTrue(SafeMathEvaluator.evaluate("10 / (5 - 5)").isFailure)
    }

    @Test
    fun `gemini function declarations omit parameters block for parameterless tools`() {
        val registry = ToolRegistry()
        registry.register(
            ToolSpec(
                name = ToolNames.DEVICE_STATUS,
                displayName = "Status",
                description = "No-arg tool",
                category = "Device",
                riskLevel = ToolRiskLevel.READ_ONLY,
            ),
        ) { ToolExecutionResult.Success("ok") }
        registry.register(
            ToolSpec(
                name = ToolNames.SET_TIMER,
                displayName = "Timer",
                description = "Has arg",
                category = "Device",
                riskLevel = ToolRiskLevel.LOCAL_ACTION,
                parameters = listOf(ToolParameter("seconds", "string", "Seconds", required = true)),
            ),
        ) { ToolExecutionResult.Success("ok") }

        val decls = registry.toGeminiFunctionDeclarations(PolicyContext(emptyMap(), DeviceCapabilities.genericFallback()))
        val noArgJson = decls[0].toString()
        val withArgJson = decls[1].toString()

        assertTrue("Parameterless Gemini tool must omit empty parameters object: $noArgJson", !noArgJson.contains("\"parameters\""))
        assertTrue("Parameterized Gemini tool must include parameters object: $withArgJson", withArgJson.contains("\"seconds\""))
    }

    @Test
    fun `local intent parser covers notes, weather, flashlight, calculator, and memory recall`() {
        val parser = LocalIntentParser()

        val note = parser.parse("Add a note buy coffee beans")
        assertEquals(ToolNames.ADD_NOTE, note?.toolName)
        assertEquals("buy coffee beans", note?.arguments?.get("title"))

        val commaNote = parser.parse("add a note, meeting on Monday.")
        assertEquals(ToolNames.ADD_NOTE, commaNote?.toolName)
        assertEquals("meeting on Monday", commaNote?.arguments?.get("title"))

        val listNotes = parser.parse("list notes")
        assertEquals(ToolNames.LIST_NOTES, listNotes?.toolName)

        val weather = parser.parse("What is the weather in Tokyo?")
        assertEquals(ToolNames.GET_WEATHER, weather?.toolName)
        assertEquals("Tokyo", weather?.arguments?.get("city"))

        val weatherNow = parser.parse("what is the weather in Tokyo right now?")
        assertEquals(ToolNames.GET_WEATHER, weatherNow?.toolName)
        assertEquals("Tokyo", weatherNow?.arguments?.get("city"))

        val torch = parser.parse("Turn on flashlight")
        assertEquals(ToolNames.TOGGLE_FLASHLIGHT, torch?.toolName)
        assertEquals("true", torch?.arguments?.get("state"))

        val calc = parser.parse("calculate (125 * 8) + 42")
        assertEquals(ToolNames.CALCULATE, calc?.toolName)
        assertEquals(1042.0, SafeMathEvaluator.evaluate(calc!!.arguments["expression"]!!).getOrThrow(), 0.001)

        val recall = parser.parse("what do you remember about me?")
        assertEquals(ToolNames.SEARCH_MEMORY, recall?.toolName)
    }

    @Test
    fun `local intent parser handles spoken voice punctuation, wake prefixes, and spotify playback`() {
        val parser = LocalIntentParser()

        val timePunct = parser.parse("Hey FRIDAY, what time is it?")
        assertEquals(ToolNames.DEVICE_STATUS, timePunct?.toolName)

        val notesPunct = parser.parse("FRIDAY, show my notes.")
        assertEquals(ToolNames.LIST_NOTES, notesPunct?.toolName)

        val openSpotify = parser.parse("Hey FRIDAY, open Spotify please.")
        assertEquals(ToolNames.OPEN_APP, openSpotify?.toolName)
        assertEquals("Spotify", openSpotify?.arguments?.get("app_name"))

        val playOnSpotify = parser.parse("Play Multo on Spotify.")
        assertEquals(ToolNames.PLAY_MUSIC, playOnSpotify?.toolName)
        assertEquals("Multo", playOnSpotify?.arguments?.get("query"))
        assertEquals("Spotify", playOnSpotify?.arguments?.get("app"))

        val playByArtist = parser.parse("Hey Friday, play Alice by GDEE")
        assertEquals(ToolNames.PLAY_MUSIC, playByArtist?.toolName)
        assertEquals("Alice by GDEE", playByArtist?.arguments?.get("query"))

        // Natural polite phrasing & direct song requests bypass LLM latency completely
        val naturalPlaySong = parser.parse("Can you play me the song Mr lover man")
        assertEquals(ToolNames.PLAY_MUSIC, naturalPlaySong?.toolName)
        assertEquals("Mr lover man", naturalPlaySong?.arguments?.get("query"))

        val directPlaySong = parser.parse("Could you please play Multo")
        assertEquals(ToolNames.PLAY_MUSIC, directPlaySong?.toolName)
        assertEquals("Multo", directPlaySong?.arguments?.get("query"))

        val politeOpenApp = parser.parse("Could you open Discord for me please?")
        assertEquals(ToolNames.OPEN_APP, politeOpenApp?.toolName)
        assertEquals("Discord", politeOpenApp?.arguments?.get("app_name"))

        // Non-music games & Spotify chart questions must NOT be hijacked by local play_music
        assertNull(parser.parse("play Valorant"))
        assertNull(parser.parse("play a game of chess"))
        assertNull(parser.parse("whats the top 10 spotify songs in the philippines right now?"))
    }
}
