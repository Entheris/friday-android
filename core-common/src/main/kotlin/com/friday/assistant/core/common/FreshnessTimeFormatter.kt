package com.friday.assistant.core.common

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Unified RSS / ISO-8601 / epoch freshness timestamp parser and relative age formatter.
 * Used across news feeds, Valorant patch/VLR updates, gaming deals, chat cards, and Briefing footers.
 */
object FreshnessTimeFormatter {
    private val SHORT_DATE_FMT = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    private val FULL_DATE_FMT = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
    private val CLOCK_FMT = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val GAMERPOWER_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val RSS_FALLBACK_FMTS = listOf(
        DateTimeFormatter.RFC_1123_DATE_TIME,
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss zzz", Locale.US),
        DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US),
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.US),
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.US),
    )

    fun parseToEpochMillis(raw: String): Long {
        val s = raw.trim()
        if (s.isEmpty()) return 0L

        // 1. ISO-8601 instant / offset (e.g. 2026-11-24T15:00:00Z, 2026-12-12T10:30:00+08:00)
        runCatching { return Instant.parse(s).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(s).toInstant().toEpochMilli() }

        // 2. Standard RFC-1123 / RSS pubDate formats
        for (fmt in RSS_FALLBACK_FMTS) {
            runCatching {
                return ZonedDateTime.parse(s, fmt).toInstant().toEpochMilli()
            }
            runCatching {
                return LocalDate.parse(s, fmt).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }
        }

        // 3. GamerPower "yyyy-MM-dd HH:mm:ss" (UTC)
        runCatching {
            return LocalDateTime.parse(s, GAMERPOWER_FMT).toInstant(ZoneOffset.UTC).toEpochMilli()
        }

        // 4. Date-only ISO "yyyy-MM-dd"
        runCatching {
            return LocalDate.parse(s.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }

        return 0L
    }

    fun formatRelativeAgo(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        includeShortDate: Boolean = true,
    ): String {
        if (timestampMs <= 0L) return ""
        val diffMs = (nowMs - timestampMs).coerceAtLeast(0L)
        val mins = diffMs / 60_000L
        val hours = diffMs / 3_600_000L
        val days = diffMs / 86_400_000L
        val zoned = Instant.ofEpochMilli(timestampMs).atZone(zoneId)

        return when {
            mins < 1L -> "Just now"
            mins < 60L -> "${mins}m ago"
            hours < 24L -> if (includeShortDate) "${hours}h ago · ${zoned.format(SHORT_DATE_FMT)}" else "${hours}h ago"
            days < 7L -> if (includeShortDate) "${days}d ago · ${zoned.format(SHORT_DATE_FMT)}" else "${days}d ago"
            else -> "${zoned.format(FULL_DATE_FMT)} (${days}d ago)"
        }
    }

    fun formatCheckedAt(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        if (timestampMs <= 0L) return ""
        val diffMs = (nowMs - timestampMs).coerceAtLeast(0L)
        val mins = diffMs / 60_000L
        val clock = Instant.ofEpochMilli(timestampMs).atZone(zoneId).format(CLOCK_FMT)
        return when {
            mins < 1L -> "Updated just now · $clock"
            mins < 60L -> "Updated ${mins}m ago · $clock"
            else -> "Updated $clock"
        }
    }

    fun formatShortDateAndTime(timestampMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (timestampMs <= 0L) return ""
        val zoned = Instant.ofEpochMilli(timestampMs).atZone(zoneId)
        return "${zoned.format(SHORT_DATE_FMT)} · ${zoned.format(CLOCK_FMT)}"
    }
}
