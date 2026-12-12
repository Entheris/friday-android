package com.friday.assistant.core.tools

data class ParsedLocalIntent(
    val toolName: String,
    val arguments: Map<String, String>,
    val confidenceReason: String,
)

/**
 * Deterministic fast-path intent parser for unambiguous local/offline commands.
 * Returns null for open-ended reasoning requests so [FridayBrain] delegates to an LLM instead of guessing.
 */
class LocalIntentParser {

    fun parse(input: String): ParsedLocalIntent? {
        var raw = WAKE_PREFIX_REGEX.replace(input.trim(), "").trim()
        // Strip natural conversational politeness prefixes ("Can you please ...", "Could you ...")
        var stripGuard = 0
        while (raw.isNotEmpty() && stripGuard < 3) {
            val next = POLITE_PREFIX_REGEX.replace(raw, "").trim()
            if (next == raw) break
            raw = next
            stripGuard++
        }
        if (raw.isEmpty()) return null
        val lower = raw.lowercase()
        val lowerNoPunct = lower.trimEnd('.', '?', '!', ',')

        // 1. Timer: "set a timer for 5 minutes", "timer 30 seconds"
        TIMER_REGEX.find(lower)?.let { match ->
            val amount = match.groupValues[1].toIntOrNull() ?: return@let
            val unit = match.groupValues[2]
            val seconds = when {
                unit.startsWith("h") -> amount * 3600
                unit.startsWith("m") -> amount * 60
                else -> amount
            }
            val label = match.groupValues.getOrNull(3)?.trim().orEmpty()
            return ParsedLocalIntent(
                toolName = ToolNames.SET_TIMER,
                arguments = buildMap {
                    put("seconds", seconds.toString())
                    if (label.isNotEmpty()) put("label", label)
                },
                confidenceReason = "Deterministic timer command",
            )
        }

        // 2. Alarm: "set an alarm for 7:30 am", "wake me up at 6:00"
        ALARM_REGEX.find(lower)?.let { match ->
            var hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull() ?: 0
            val ampm = match.groupValues[3]
            if (ampm == "pm" && hour in 1..11) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
            if (hour in 0..23 && minute in 0..59) {
                return ParsedLocalIntent(
                    toolName = ToolNames.SET_ALARM,
                    arguments = mapOf("hour" to hour.toString(), "minute" to minute.toString()),
                    confidenceReason = "Deterministic alarm command",
                )
            }
        }

        // 3. Flashlight
        if (lower.contains("flashlight") || lower.contains("torch")) {
            val enable = when {
                lower.contains("off") || lower.contains("disable") -> "false"
                lower.contains("on") || lower.contains("enable") -> "true"
                else -> "toggle"
            }
            return ParsedLocalIntent(
                toolName = ToolNames.TOGGLE_FLASHLIGHT,
                arguments = mapOf("state" to enable),
                confidenceReason = "Deterministic flashlight command",
            )
        }

        // 4. Explicit memory save: "remember that my wifi password is..." / "remember my favorite team is Sentinels"
        REMEMBER_REGEX.find(raw)?.let { match ->
            val factBody = match.groupValues[1].trim()
            if (factBody.isNotEmpty()) {
                val split = factBody.split(" is ", " = ", limit = 2)
                val key = if (split.size == 2) split[0].trim() else "note_${System.currentTimeMillis() % 10000}"
                val value = if (split.size == 2) split[1].trim() else factBody
                return ParsedLocalIntent(
                    toolName = ToolNames.SAVE_MEMORY,
                    arguments = mapOf("key" to key, "value" to value),
                    confidenceReason = "Explicit user memory command",
                )
            }
        }

        // 5. Explicit memory recall / forget
        if (lowerNoPunct.startsWith("what do you remember") ||
            lowerNoPunct == "show memory" ||
            lowerNoPunct == "list memory" ||
            lowerNoPunct == "my memory"
        ) {
            return ParsedLocalIntent(
                toolName = ToolNames.SEARCH_MEMORY,
                arguments = mapOf("query" to ""),
                confidenceReason = "Explicit memory recall command",
            )
        }
        FORGET_REGEX.find(raw)?.let { match ->
            val key = match.groupValues[1].trim()
            if (key.equals("everything", ignoreCase = true) || key.equals("all", ignoreCase = true)) {
                return ParsedLocalIntent(
                    toolName = ToolNames.WIPE_MEMORY,
                    arguments = emptyMap(),
                    confidenceReason = "Explicit full memory wipe request",
                )
            }
            if (key.isNotEmpty()) {
                return ParsedLocalIntent(
                    toolName = ToolNames.FORGET_MEMORY,
                    arguments = mapOf("key" to key),
                    confidenceReason = "Explicit memory delete command",
                )
            }
        }

        // 6. Quick notes
        NOTE_REGEX.find(raw)?.let { match ->
            val text = match.groupValues[1].trim().trimEnd('.', ';')
            if (text.isNotEmpty()) {
                return ParsedLocalIntent(
                    toolName = ToolNames.ADD_NOTE,
                    arguments = mapOf("title" to text),
                    confidenceReason = "Deterministic quick note command",
                )
            }
        }
        if (lowerNoPunct == "list notes" || lowerNoPunct == "show my notes" || lowerNoPunct == "my notes" || lowerNoPunct == "read my notes") {
            return ParsedLocalIntent(
                toolName = ToolNames.LIST_NOTES,
                arguments = emptyMap(),
                confidenceReason = "Deterministic note listing command",
            )
        }

        // 7. Quick calculator for pure arithmetic expressions: "calculate 125 * 48" or "what is 15 + 27"
        CALC_REGEX.find(lower)?.let { match ->
            val expr = match.groupValues[1].trim()
            if (expr.isNotEmpty() && expr.all { it in "0123456789+-*/(). " } && expr.any { it in "+-*/" }) {
                return ParsedLocalIntent(
                    toolName = ToolNames.CALCULATE,
                    arguments = mapOf("expression" to expr),
                    confidenceReason = "Deterministic arithmetic expression",
                )
            }
        }

        // 8. Device status / time
        if (lowerNoPunct == "what time is it" ||
            lowerNoPunct == "what's the time" ||
            lowerNoPunct == "whats the time" ||
            lowerNoPunct == "current time" ||
            lowerNoPunct == "time" ||
            lowerNoPunct == "date" ||
            lowerNoPunct == "what's the date" ||
            lowerNoPunct == "what date is it"
        ) {
            return ParsedLocalIntent(
                toolName = ToolNames.DEVICE_STATUS,
                arguments = emptyMap(),
                confidenceReason = "Deterministic clock & device status request",
            )
        }

        // 8b. Play music: "play Multo on Spotify", "can you play me the song Mr lover man", "play Alice by GDEE", "play Multo"
        PLAY_MUSIC_ON_APP_REGEX.find(raw)?.let { match ->
            val song = cleanMusicQuery(match.groupValues[1])
            val app = match.groupValues[2].trim().trimEnd('.', '?', '!')
            if (song.isNotEmpty()) {
                return ParsedLocalIntent(
                    toolName = ToolNames.PLAY_MUSIC,
                    arguments = buildMap {
                        put("query", song)
                        if (app.isNotEmpty()) put("app", app)
                    },
                    confidenceReason = "Deterministic music playback command",
                )
            }
        }
        PLAY_MUSIC_BY_ARTIST_REGEX.find(raw)?.let { match ->
            val rawQuery = match.groupValues[1].ifBlank { match.groupValues.getOrNull(2).orEmpty() }
            val query = cleanMusicQuery(rawQuery)
            if (query.isNotEmpty()) {
                return ParsedLocalIntent(
                    toolName = ToolNames.PLAY_MUSIC,
                    arguments = mapOf("query" to query),
                    confidenceReason = "Deterministic song playback command",
                )
            }
        }
        PLAY_MUSIC_DIRECT_REGEX.find(raw)?.let { match ->
            val candidate = cleanMusicQuery(match.groupValues[1])
            val candLower = candidate.lowercase()
            val words = candLower.split(Regex("""\s+""")).filter { it.isNotBlank() }
            val isNonMusicTarget = candLower.isEmpty() ||
                words.size > 7 ||
                NON_MUSIC_PLAY_TARGETS.any { candLower == it || candLower.startsWith("$it ") } ||
                candLower.startsWith("a game") ||
                candLower.startsWith("some game") ||
                candLower.startsWith("with ") ||
                candLower.contains("video") ||
                candLower.contains("trailer")
            if (!isNonMusicTarget) {
                return ParsedLocalIntent(
                    toolName = ToolNames.PLAY_MUSIC,
                    arguments = mapOf("query" to candidate),
                    confidenceReason = "Deterministic direct music play command",
                )
            }
        }

        // 9. Open app: "open spotify", "can you launch youtube", "open up discord please"
        OPEN_APP_REGEX.find(raw.trimEnd('.', '?', '!'))?.let { match ->
            val appName = OPEN_APP_TRAILING_NOISE.replace(match.groupValues[1].trim(), "").trim()
            if (appName.isNotEmpty() && !appName.equals("world monitor", ignoreCase = true)) {
                return ParsedLocalIntent(
                    toolName = ToolNames.OPEN_APP,
                    arguments = mapOf("app_name" to appName),
                    confidenceReason = "Deterministic app launch command",
                )
            }
        }

        // 10. World monitor / Philippines & global briefing
        if (lower.contains("world monitor") ||
            lower.contains("what's happening around the world") ||
            lower.contains("whats happening around the world") ||
            lower.contains("philippines news") ||
            lower.contains("philippine news") ||
            lower.contains("ph news") ||
            lower.contains("what's happening in the philippines") ||
            lower.contains("whats happening in the philippines") ||
            lower.contains("balita") ||
            lower.contains("world briefing") ||
            lower == "daily briefing" ||
            lower == "news"
        ) {
            return ParsedLocalIntent(
                toolName = ToolNames.WORLD_MONITOR,
                arguments = emptyMap(),
                confidenceReason = "Philippines & World Monitor briefing request",
            )
        }

        // 11. Weather
        WEATHER_REGEX.find(raw)?.let { match ->
            val rawCity = match.groupValues.getOrNull(1)?.trim().orEmpty()
            val city = WEATHER_TRAILING_NOISE.replace(rawCity, "").trim().trimEnd(',', '.')
            return ParsedLocalIntent(
                toolName = ToolNames.GET_WEATHER,
                arguments = if (city.isNotEmpty()) mapOf("city" to city) else emptyMap(),
                confidenceReason = "Weather query",
            )
        }

        // 12. Unread notifications summary
        if (lower.contains("my notifications") || lower.contains("read notifications") || lower.contains("unread notifications")) {
            return ParsedLocalIntent(
                toolName = ToolNames.LIST_NOTIFICATIONS,
                arguments = emptyMap(),
                confidenceReason = "Notification summary request",
            )
        }

        return null
    }

    private fun cleanMusicQuery(raw: String): String = PLAY_TRAILING_NOISE
        .replace(raw.trim().trimEnd('.', '?', '!', ','), "")
        .trim()

    companion object {
        private val WAKE_PREFIX_REGEX = Regex("""(?i)^(?:hey\s+|ok\s+|okay\s+|hi\s+)?friday\s*[,:;\-!\s]+""")
        private val POLITE_PREFIX_REGEX = Regex(
            """(?i)^(?:(?:can|could|would|will)\s+you\s+|please\s+|kindly\s+|go\s+ahead\s+and\s+|help\s+me\s+)""",
        )
        private val TIMER_REGEX = Regex("""(?:set\s+(?:a\s+)?)?timer\s+(?:for\s+)?(\d+)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)(?:\s+(?:for|called|labeled)\s+(.+))?""")
        private val ALARM_REGEX = Regex("""(?:set\s+(?:an\s+)?alarm\s+(?:for\s+)?|wake\s+me\s+(?:up\s+)?at\s+)(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""")
        private val REMEMBER_REGEX = Regex("""(?i)^remember\s+(?:that\s+)?(.+)$""")
        private val FORGET_REGEX = Regex("""(?i)^forget\s+(?:about\s+)?(.+)$""")
        private val NOTE_REGEX = Regex("""(?i)^(?:add\s+a?\s*note|take\s+a?\s*note|note\s+down|remind\s+me\s+to)\s*[,:;\-\.]*\s*(.+)$""")
        private val CALC_REGEX = Regex("""^(?:calculate|compute|what\s+is|eval)\s+([0-9+\-*/().\s]+)\??$""")
        private val PLAY_MUSIC_ON_APP_REGEX = Regex(
            """(?i)^(?:play|put\s+on|queue)\s+(?:me\s+)?(?:the\s+song\s+|a\s+song\s+|song\s+|the\s+track\s+|track\s+|music\s+)?(.+?)\s+(?:on|in|using)\s+(spotify|youtube\s+music|yt\s+music|apple\s+music|music)(?:\s+(?:please|now|for\s+me|po))*[\s.!?]*$""",
        )
        private val PLAY_MUSIC_BY_ARTIST_REGEX = Regex(
            """(?i)^(?:play|put\s+on|queue)\s+(?:me\s+)?(?:(?:the\s+song|a\s+song|song|the\s+track|track|music)\s+([A-Za-z0-9\s'",&.\-]+)|([A-Za-z0-9\s'",&.\-]{2,44}\s+by\s+[A-Za-z0-9\s'",&.\-]{2,36}))[\s.!?]*$""",
        )
        private val PLAY_MUSIC_DIRECT_REGEX = Regex(
            """(?i)^(?:play|put\s+on)\s+(?:me\s+)?([A-Za-z0-9][A-Za-z0-9\s'",&.\-]{1,46})[\s.!?]*$""",
        )
        private val PLAY_TRAILING_NOISE = Regex("""(?i)(?:\s+(?:please|for\s+me|right\s+now|now|po))+\s*$""")
        private val NON_MUSIC_PLAY_TARGETS = setOf(
            "valorant", "dota", "dota 2", "league", "league of legends", "lol", "cs2", "csgo",
            "counter strike", "minecraft", "roblox", "genshin", "mobile legends", "mlbb", "cod",
            "call of duty", "fortnite", "apex", "overwatch", "chess", "poker", "basketball",
            "football", "soccer", "tennis", "piano", "guitar", "drums", "violin", "games", "game",
            "the game", "it", "this", "that", "something", "anything", "youtube", "netflix",
        )
        private val OPEN_APP_REGEX = Regex("""(?i)^(?:open(?:\s+up)?|launch)\s+([A-Za-z0-9\s._+\-]{2,36})$""")
        private val OPEN_APP_TRAILING_NOISE = Regex("""(?i)(?:\s+(?:app|please|for\s+me|now|po))+\s*$""")
        private val WEATHER_REGEX = Regex("""(?i)^(?:what(?:'s| is)\s+the\s+)?weather(?:\s+(?:in|for|at)\s+([A-Za-z\s,\-]{2,48}))?\??$""")
        private val WEATHER_TRAILING_NOISE = Regex(
            """(?i)(?:\s+(?:right\s+now|currently|today|tonight|tomorrow|this\s+morning|this\s+afternoon|this\s+evening|now|please|po))+\s*$""",
        )
    }
}

object ToolNames {
    const val SET_TIMER = "set_timer"
    const val SET_ALARM = "set_alarm"
    const val TOGGLE_FLASHLIGHT = "toggle_flashlight"
    const val OPEN_APP = "open_app"
    const val PLAY_MUSIC = "play_music"
    const val DEVICE_STATUS = "device_status"
    const val CALCULATE = "calculate"
    const val SAVE_MEMORY = "save_memory"
    const val SEARCH_MEMORY = "search_memory"
    const val FORGET_MEMORY = "forget_memory"
    const val WIPE_MEMORY = "wipe_memory"
    const val ADD_NOTE = "add_note"
    const val LIST_NOTES = "list_notes"
    const val DRAFT_SMS = "draft_sms"
    const val DRAFT_CALL = "draft_call"
    const val DRAFT_EMAIL = "draft_email"
    const val CREATE_CALENDAR_EVENT = "create_calendar_event"
    const val GET_WEATHER = "get_weather"
    const val WORLD_MONITOR = "world_monitor"
    const val WEB_RESEARCH = "web_research"
    const val TWITCH_STATUS = "twitch_status"
    const val VALORANT_ESPORTS = "valorant_esports"
    const val GAMING_COMMUNITY = "gaming_community"
    const val MUSIC_CHARTS = "music_charts"
    const val LIST_NOTIFICATIONS = "list_notifications"
    const val START_SCREEN_SHARE = "start_screen_share"
    const val RUN_CUSTOM_WEBHOOK = "run_custom_webhook"
}
