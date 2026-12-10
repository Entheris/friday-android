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
}
