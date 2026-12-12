package com.friday.assistant.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class RelativeDateAndFreshnessTest {

    @Test
    fun `relative date resolver scans vague weekday, relative, and explicit dates accurately`() {
        val satDec12 = LocalDate.of(2026, 12, 12)

        val mon = RelativeDateResolver.resolve("meeting on Monday", today = satDec12)
        assertNotNull(mon)
        assertEquals("2026-12-14", mon!!.isoDate)
        assertEquals("Mon, Dec 14, 2026", mon.fullLabel())
        assertEquals("in 2d", RelativeDateResolver.formatCountdown(mon.isoDate, today = satDec12))

        val nextFri = RelativeDateResolver.resolve("dentist next Friday at 3:30pm", today = satDec12)
        assertNotNull(nextFri)
        assertEquals("2026-12-18", nextFri!!.isoDate)
        assertEquals("Fri, Dec 18, 2026 · 3:30 PM", nextFri.fullLabel())

        val tmr = RelativeDateResolver.resolve("buy groceries tomorrow at 9am", today = satDec12)
        assertEquals("2026-12-13", tmr!!.isoDate)
        assertEquals("Sun, Dec 13, 2026 · 9:00 AM", tmr.fullLabel())
        assertEquals("Tomorrow", RelativeDateResolver.formatCountdown(tmr.isoDate, today = satDec12))

        val inDays = RelativeDateResolver.resolve("pay bills in 5 days", today = satDec12)
        assertEquals("2026-12-17", inDays!!.isoDate)

        val rollover = RelativeDateResolver.resolve("flight on Jan 5", today = satDec12)
        assertEquals("2027-01-05", rollover!!.isoDate)

        val cal = RelativeDateResolver.buildUpcomingWeekCalendar(satDec12)
        assertTrue(cal.contains("Today (Sat Dec 12, 2026)"))
        assertTrue(cal.contains("Mon Dec 14"))
    }

    @Test
    fun `freshness time formatter parses rss, iso, and gamerpower timestamps into relative ages`() {
        val nowMs = Instant.parse("2026-12-12T12:00:00Z").toEpochMilli()

        val minsTs = FreshnessTimeFormatter.parseToEpochMillis("Sat, 12 Dec 2026 11:36:00 GMT")
        assertEquals("24m ago", FreshnessTimeFormatter.formatRelativeAgo(minsTs, nowMs, ZoneOffset.UTC))

        val hoursTs = FreshnessTimeFormatter.parseToEpochMillis("Sat, 12 Dec 2026 09:00:00 +0000")
        assertEquals("3h ago · Dec 12", FreshnessTimeFormatter.formatRelativeAgo(hoursTs, nowMs, ZoneOffset.UTC))

        val gpTs = FreshnessTimeFormatter.parseToEpochMillis("2026-12-10 12:00:00")
        assertEquals("2d ago · Dec 10", FreshnessTimeFormatter.formatRelativeAgo(gpTs, nowMs, ZoneOffset.UTC))

        val patchTs = FreshnessTimeFormatter.parseToEpochMillis("2026-11-24T12:00:00Z")
        assertEquals("Nov 24, 2026 (18d ago)", FreshnessTimeFormatter.formatRelativeAgo(patchTs, nowMs, ZoneOffset.UTC))
    }
}
