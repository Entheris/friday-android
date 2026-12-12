package com.friday.assistant.core.common

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class ResolvedDateInfo(
    val isoDate: String,
    val displayLabel: String,
    val timeLabel: String = "",
    val matchedPhrase: String = "",
) {
    fun fullLabel(): String = if (timeLabel.isNotBlank()) "$displayLabel · $timeLabel" else displayLabel
}

/**
 * Deterministic relative & natural date scanner for notes, reminders, and briefings.
 * Resolves vague references like "meeting on Monday", "next Friday at 3pm", "tomorrow",
 * "in 3 days", or "Dec 25" into exact calendar dates relative to today.
 */
object RelativeDateResolver {
    private val DISPLAY_FMT = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)
    private val SHORT_FMT = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    private val TIME_REGEX = Regex("""(?i)\b(?:at\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b|\bat\s+(\d{1,2}):(\d{2})\b""")
    private val IN_DAYS_REGEX = Regex("""(?i)\bin\s+(\d{1,3})\s+days?\b""")
    private val IN_WEEKS_REGEX = Regex("""(?i)\bin\s+(\d{1,2})\s+weeks?\b""")
    private val WEEKDAY_REGEX = Regex(
        """(?i)\b(?:(this|next|coming|on)\s+)?(monday|mon|tuesday|tue|tues|wednesday|wed|thursday|thu|thur|thurs|friday|fri|saturday|sat|sunday|sun)\b""",
    )
    private val MONTH_DAY_REGEX = Regex(
        """(?i)\b(january|jan|february|feb|march|mar|april|apr|may|june|jun|july|jul|august|aug|september|sep|sept|october|oct|november|nov|december|dec)\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s*(\d{4}))?\b""",
    )

    fun resolve(text: String, today: LocalDate = LocalDate.now(ZoneId.systemDefault())): ResolvedDateInfo? {
        if (text.isBlank()) return null
        val lower = text.lowercase(Locale.US)
        val timeLabel = extractTimeLabel(text)

        // 1. Explicit Month + Day (e.g. "Dec 25", "January 5, 2027")
        MONTH_DAY_REGEX.find(text)?.let { m ->
            val month = parseMonth(m.groupValues[1]) ?: return@let
            val day = m.groupValues[2].toIntOrNull() ?: return@let
            val explicitYear = m.groupValues[3].toIntOrNull()
            val candidateYear = explicitYear ?: today.year
            val safeDate = runCatching { LocalDate.of(candidateYear, month, day) }.getOrNull() ?: return@let
            val finalDate = if (explicitYear == null && safeDate.isBefore(today)) {
                runCatching { LocalDate.of(candidateYear + 1, month, day) }.getOrDefault(safeDate)
            } else {
                safeDate
            }
            return buildInfo(finalDate, timeLabel, m.value)
        }

        // 2. "day after tomorrow" / "tomorrow" / "tmr" / "today" / "tonight"
        when {
            lower.contains("day after tomorrow") -> return buildInfo(today.plusDays(2), timeLabel, "day after tomorrow")
            Regex("""(?i)\b(tomorrow|tmr|tmrw)\b""").containsMatchIn(text) -> return buildInfo(today.plusDays(1), timeLabel, "tomorrow")
            Regex("""(?i)\b(today|tonight)\b""").containsMatchIn(text) -> return buildInfo(today, timeLabel, "today")
        }

        // 3. "in N days" / "in N weeks"
        IN_DAYS_REGEX.find(text)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return@let
            return buildInfo(today.plusDays(n), timeLabel, m.value)
        }
        IN_WEEKS_REGEX.find(text)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return@let
            return buildInfo(today.plusWeeks(n), timeLabel, m.value)
        }

        // 4. Weekday mentions ("on Monday", "next Monday", "Friday", "this Wednesday")
        WEEKDAY_REGEX.find(text)?.let { m ->
            val modifier = m.groupValues[1].lowercase(Locale.US)
            val dow = parseDayOfWeek(m.groupValues[2]) ?: return@let
            val target = when {
                modifier == "this" -> today.with(TemporalAdjusters.nextOrSame(dow))
                modifier == "next" -> today.with(TemporalAdjusters.next(dow))
                else -> {
                    // For "meeting on Monday" when today is Saturday -> next Monday (+2d).
                    // If today IS already Monday and someone says "meeting on Monday", keep today unless "next" was specified.
                    if (today.dayOfWeek == dow) today else today.with(TemporalAdjusters.next(dow))
                }
            }
            return buildInfo(target, timeLabel, m.value)
        }

        // 5. "this weekend" / "next week"
        when {
            lower.contains("this weekend") -> {
                val target = if (today.dayOfWeek == DayOfWeek.SATURDAY || today.dayOfWeek == DayOfWeek.SUNDAY) {
                    today
                } else {
                    today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))
                }
                return buildInfo(target, timeLabel, "this weekend")
            }
            lower.contains("next week") -> return buildInfo(today.plusWeeks(1), timeLabel, "next week")
        }

        return null
    }

    fun formatCountdown(isoDate: String, today: LocalDate = LocalDate.now(ZoneId.systemDefault())): String {
        val date = runCatching { LocalDate.parse(isoDate) }.getOrNull() ?: return ""
        val days = ChronoUnit.DAYS.between(today, date)
        return when {
            days == 0L -> "Today"
            days == 1L -> "Tomorrow"
            days > 1L -> "in ${days}d"
            days == -1L -> "Yesterday"
            else -> "${-days}d ago"
        }
    }

    fun buildUpcomingWeekCalendar(today: LocalDate = LocalDate.now(ZoneId.systemDefault())): String {
        return (0..7).joinToString(", ") { offset ->
            val d = today.plusDays(offset.toLong())
            val dow = d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
            val label = if (offset == 0) "Today ($dow ${d.format(SHORT_FMT)})" else "$dow ${d.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${d.dayOfMonth}"
            label
        }
    }

    private fun buildInfo(date: LocalDate, timeLabel: String, matchedPhrase: String): ResolvedDateInfo =
        ResolvedDateInfo(
            isoDate = date.toString(),
            displayLabel = date.format(DISPLAY_FMT),
            timeLabel = timeLabel,
            matchedPhrase = matchedPhrase.trim(),
        )

    private fun extractTimeLabel(text: String): String {
        val m = TIME_REGEX.find(text) ?: return ""
        return if (m.groupValues[1].isNotEmpty()) {
            val h = m.groupValues[1].toIntOrNull() ?: return ""
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3].uppercase(Locale.US)
            if (h !in 1..12 || min !in 0..59) return ""
            if (min == 0) "$h:00 $ampm" else "$h:${min.toString().padStart(2, '0')} $ampm"
        } else {
            val h24 = m.groupValues[4].toIntOrNull() ?: return ""
            val min = m.groupValues[5].toIntOrNull() ?: 0
            if (h24 !in 0..23 || min !in 0..59) return ""
            val ampm = if (h24 >= 12) "PM" else "AM"
            val h12 = when {
                h24 == 0 -> 12
                h24 > 12 -> h24 - 12
                else -> h24
            }
            "$h12:${min.toString().padStart(2, '0')} $ampm"
        }
    }

    private fun parseDayOfWeek(token: String): DayOfWeek? = when (token.lowercase(Locale.US)) {
        "monday", "mon" -> DayOfWeek.MONDAY
        "tuesday", "tue", "tues" -> DayOfWeek.TUESDAY
        "wednesday", "wed" -> DayOfWeek.WEDNESDAY
        "thursday", "thu", "thur", "thurs" -> DayOfWeek.THURSDAY
        "friday", "fri" -> DayOfWeek.FRIDAY
        "saturday", "sat" -> DayOfWeek.SATURDAY
        "sunday", "sun" -> DayOfWeek.SUNDAY
        else -> null
    }

    private fun parseMonth(token: String): Month? = when (token.lowercase(Locale.US)) {
        "january", "jan" -> Month.JANUARY
        "february", "feb" -> Month.FEBRUARY
        "march", "mar" -> Month.MARCH
        "april", "apr" -> Month.APRIL
        "may" -> Month.MAY
        "june", "jun" -> Month.JUNE
        "july", "jul" -> Month.JULY
        "august", "aug" -> Month.AUGUST
        "september", "sep", "sept" -> Month.SEPTEMBER
        "october", "oct" -> Month.OCTOBER
        "november", "nov" -> Month.NOVEMBER
        "december", "dec" -> Month.DECEMBER
        else -> null
    }
}
