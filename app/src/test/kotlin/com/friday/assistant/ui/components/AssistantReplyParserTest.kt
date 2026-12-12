package com.friday.assistant.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantReplyParserTest {

    @Test
    fun `splits multi-topic briefing into distinct categorized cards and pulls out closing question`() {
        val raw = """
            Bacolod is holding firm at 27 degrees under a clear sky with high humidity.

            On the local front, Bacolod is hosting the MMFF Parade and preparing for Batang Pinoy.

            In Valorant updates, patch version 13.11 is active and G2 started 2-0 at Red Bull Home Ground
            with strong form.

            Over on Steam Philippines, Spyro Reignited Trilogy is 90 percent off for ₱240.

            Shall I pull up the detailed VCT match schedule, boss?
        """.trimIndent()

        val parsed = AssistantReplyParser.parse(raw)
        assertNull(parsed.introLine)
        assertEquals(4, parsed.cards.size)
        assertEquals(ReplyTopicKind.WEATHER, parsed.cards[0].kind)
        assertEquals(ReplyTopicKind.NEWS, parsed.cards[1].kind)
        assertEquals(ReplyTopicKind.VALORANT, parsed.cards[2].kind)
        assertTrue(
            "Mid-sentence newline should be normalized cleanly",
            parsed.cards[2].text.contains("Red Bull Home Ground with strong form"),
        )
        assertEquals(ReplyTopicKind.DEALS, parsed.cards[3].kind)
        assertEquals("Shall I pull up the detailed VCT match schedule, boss?", parsed.closingQuestion)
    }

    @Test
    fun `keeps short single-paragraph reply as one clean card without intro or closing split`() {
        val parsed = AssistantReplyParser.parse("18 * 24 = 432")
        assertNull(parsed.introLine)
        assertNull(parsed.closingQuestion)
        assertEquals(1, parsed.cards.size)
        assertEquals(ReplyTopicKind.GENERAL, parsed.cards[0].kind)
    }

    @Test
    fun `splits multi-item game bullet list into separate scannable cards`() {
        val raw = """
            Top deals right now:
            - Project Zomboid is 40% off on Steam for ₱449.
            - Valorant Patch 13.11 is live with VCT Pacific matches ahead.
            - Call of Juarez: Gunslinger is a free PC giveaway on Steam.
        """.trimIndent()

        val parsed = AssistantReplyParser.parse(raw)
        assertEquals("Top deals right now:", parsed.introLine)
        assertEquals(3, parsed.cards.size)
        assertEquals(ReplyTopicKind.DEALS, parsed.cards[0].kind)
        assertEquals(ReplyTopicKind.VALORANT, parsed.cards[1].kind)
        assertEquals(ReplyTopicKind.DEALS, parsed.cards[2].kind)
    }

    @Test
    fun `accurately distinguishes local news, general gaming steam charts news, and valorant coaching updates`() {
        assertEquals(
            ReplyTopicKind.NEWS,
            AssistantReplyParser.classifyTopic("In local news, Provincial Administrator recommended terminating the contract over a delayed Capitol project."),
        )
        assertEquals(
            ReplyTopicKind.GAMING,
            AssistantReplyParser.classifyTopic("In broader gaming updates, PC Gamer reports BioShock remake ambitions and Silksong surging up the Steam charts."),
        )
        assertEquals(
            ReplyTopicKind.DEALS,
            AssistantReplyParser.classifyTopic("Project Zomboid is currently marked down 40% to ₱449 on Steam Philippines."),
        )
        assertEquals(
            ReplyTopicKind.VALORANT,
            AssistantReplyParser.classifyTopic("Full Sense's coaching staff is structured differently, with cbbk handling head coaching duties."),
        )
    }
}
