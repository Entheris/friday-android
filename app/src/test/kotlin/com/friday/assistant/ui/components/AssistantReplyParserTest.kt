package com.friday.assistant.ui.components

import com.friday.assistant.core.common.ToolTraceEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    @Test
    fun `card freshness footer surfaces resolved note dates and valorant patch release age`() {
        val noteFooter = buildCardFreshnessFooter(
            section = ReplyCardSection(ReplyTopicKind.PERSONAL, "Noted — added \"meeting on Monday\" scheduled for Mon, Dec 14, 2026."),
            messageTimestampMs = 1797078000000L,
            toolTrace = listOf(ToolTraceEntry("add_note", "{title=meeting on Monday}", "OK", 8L)),
        )
        assertNotNull(noteFooter)
        assertTrue("Expected scheduled date in footer: $noteFooter", noteFooter!!.contains("Scheduled"))
        assertTrue("Expected encrypted vault tag: $noteFooter", noteFooter.contains("Encrypted vault"))

        val valFooter = buildCardFreshnessFooter(
            section = ReplyCardSection(ReplyTopicKind.VALORANT, "Valorant is running patch v13.11 with Red Bull Home Ground active."),
            messageTimestampMs = 1797078000000L,
            toolTrace = listOf(
                ToolTraceEntry(
                    toolName = "valorant_esports",
                    argumentsSummary = "{}",
                    status = "OK",
                    durationMs = 420L,
                    outputPreview = "Valorant Live Patch/Client: v13.11.00 (release-13.11, released Nov 24, 2026 (18d ago))",
                ),
            ),
        )
        assertNotNull(valFooter)
        assertTrue("Expected Riot & VLR.gg patch release label: $valFooter", valFooter!!.contains("Riot & VLR.gg"))
        assertTrue("Card footer must NOT contain 'API': $valFooter", !valFooter.contains("API"))
        assertTrue("Expected patch date info: $valFooter", valFooter.contains("Nov 24, 2026 (18d ago)"))

        val spotifyFooter = buildCardFreshnessFooter(
            section = ReplyCardSection(ReplyTopicKind.MUSIC, "Spotify Daily Top Songs in the Philippines: 1. Alice by GDEE (1,424,366 daily streams)."),
            messageTimestampMs = 1797078000000L,
            toolTrace = listOf(
                ToolTraceEntry(
                    toolName = "music_charts",
                    argumentsSummary = "{country=philippines}",
                    status = "OK",
                    durationMs = 310L,
                    outputPreview = "Spotify Daily Top Songs (Philippines — Chart date: Dec 10, 2026 · 2d ago):\n1. Alice by GDEE",
                ),
            ),
        )
        assertNotNull(spotifyFooter)
        assertTrue("Expected Spotify Charts source label: $spotifyFooter", spotifyFooter!!.contains("Spotify Charts"))
        assertTrue("Expected chart date in footer: $spotifyFooter", spotifyFooter.contains("Dec 10, 2026"))
        assertTrue("Spotify footer must NOT contain 'API': $spotifyFooter", !spotifyFooter.contains("API"))

        // Astronomy "radiant point" must NOT be misclassified as Valorant or attributed to Riot & VLR.gg
        val meteorText = "Yes, the Geminid meteor shower is visible tonight when the radiant point climbs high in the sky."
        assertTrue(
            "Astronomy radiant point must not classify as VALORANT",
            AssistantReplyParser.classifyTopic(meteorText) != ReplyTopicKind.VALORANT,
        )
        val meteorFooter = buildCardFreshnessFooter(
            section = ReplyCardSection(AssistantReplyParser.classifyTopic(meteorText), meteorText),
            messageTimestampMs = 1797078000000L,
            toolTrace = listOf(ToolTraceEntry("web_research", "{query=geminid}", "OK", 220L)),
        )
        assertNotNull(meteorFooter)
        assertTrue("Web search card must be attributed to Web cross-check, not Riot: $meteorFooter", meteorFooter!!.contains("Web cross-check"))
        assertTrue("Must not attribute web search card to Riot: $meteorFooter", !meteorFooter.contains("Riot"))
    }
}
