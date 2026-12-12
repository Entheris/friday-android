package com.friday.assistant.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.friday.assistant.core.common.FreshnessTimeFormatter
import com.friday.assistant.core.common.RelativeDateResolver
import com.friday.assistant.core.common.ToolTraceEntry
import com.friday.assistant.ui.theme.FridayColors
import kotlinx.coroutines.delay

enum class ReplyTopicKind(val badgeLabel: String) {
    VALORANT("VALORANT"),
    DEALS("STEAM & DEALS"),
    GAMING("GAMING"),
    TWITCH("TWITCH"),
    MUSIC("SPOTIFY & MUSIC"),
    WEATHER("WEATHER"),
    NEWS("LOCAL BRIEF"),
    PERSONAL("PERSONAL"),
    GENERAL(""),
}

data class ReplyCardSection(
    val kind: ReplyTopicKind,
    val text: String,
)

data class StructuredAssistantReply(
    val introLine: String? = null,
    val cards: List<ReplyCardSection>,
    val closingQuestion: String? = null,
)

/**
 * Splits multi-topic / multi-game assistant responses into clean, individually separated cards
 * so users never have to wade through a single dense wall of text.
 */
object AssistantReplyParser {
    private val PARAGRAPH_SPLIT = Regex("""\n\s*\n+""")
    private val BULLET_PREFIX = Regex("""^[\t ]*(?:[-*•]|\d+\.)\s+""")

    fun parse(raw: String, isError: Boolean = false): StructuredAssistantReply {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || isError) {
            return StructuredAssistantReply(cards = listOf(ReplyCardSection(ReplyTopicKind.GENERAL, trimmed)))
        }

        val rawBlocks = PARAGRAPH_SPLIT.split(trimmed)
            .map { block -> normalizeParagraph(block) }
            .filter { it.isNotBlank() }

        if (rawBlocks.size <= 1) {
            // Check if a single block has multiple bulleted lines (e.g., list of games or notes)
            val lines = trimmed.lines().map { it.trim() }.filter { it.isNotBlank() }
            val bulletLines = lines.filter { BULLET_PREFIX.containsMatchIn(it) }
            if (bulletLines.size in 2..6 && bulletLines.size >= lines.size - 1) {
                val intro = lines.firstOrNull()?.takeIf { !BULLET_PREFIX.containsMatchIn(it) }
                val cards = bulletLines.map { line ->
                    val cleanLine = BULLET_PREFIX.replace(line, "").trim()
                    ReplyCardSection(classifyTopic(cleanLine), cleanLine)
                }
                return StructuredAssistantReply(introLine = intro, cards = cards)
            }
            return StructuredAssistantReply(
                cards = listOf(ReplyCardSection(ReplyTopicKind.GENERAL, rawBlocks.firstOrNull() ?: trimmed)),
            )
        }

        val working = rawBlocks.toMutableList()
        var intro: String? = null
        var closing: String? = null

        // Pull short lead-in greeting out of the first card when 2+ content cards follow
        if (working.size >= 3 && working.first().length <= 95 && !looksLikeSubstantiveFact(working.first())) {
            intro = working.removeAt(0)
        }

        // Pull short trailing follow-up question out below the cards so it reads naturally
        if (working.size >= 2 && working.last().endsWith("?") && working.last().length <= 150) {
            closing = working.removeAt(working.lastIndex)
        }

        val cards = working.map { block ->
            ReplyCardSection(kind = classifyTopic(block), text = block)
        }
        return StructuredAssistantReply(introLine = intro, cards = cards, closingQuestion = closing)
    }

    internal fun normalizeParagraph(block: String): String {
        val lines = block.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.size <= 1) return lines.firstOrNull().orEmpty()
        // Keep intentional bulleted lists on separate lines, but collapse stray mid-sentence wraps
        val hasBullets = lines.any { BULLET_PREFIX.containsMatchIn(it) }
        return if (hasBullets) {
            lines.joinToString("\n")
        } else {
            lines.joinToString(" ").replace(Regex("""\s+([,.;:!?])"""), "$1").replace(Regex("""\s{2,}"""), " ")
        }
    }

    private fun looksLikeSubstantiveFact(text: String): Boolean {
        val l = text.lowercase()
        return text.any { it.isDigit() } ||
            l.contains("patch") || l.contains("pesos") || l.contains("₱") ||
            l.contains("degrees") || l.contains("versus") || l.contains("defeated")
    }

    internal fun classifyTopic(text: String): ReplyTopicKind {
        val l = text.lowercase()
        return when {
            l.contains("valorant") || l.contains("vct") || l.contains("vlr.gg") ||
                l.contains("red bull home ground") || l.contains("paper rex") ||
                l.contains("full sense") || l.contains("rex regum") ||
                l.contains("sentinels") || l.contains("fnatic") ||
                l.contains("head coach") || l.contains("coaching staff") ||
                l.contains("roster updates") || l.contains("patch version") -> ReplyTopicKind.VALORANT

            l.contains("percent off") || l.contains("% off") || l.contains("marked down") ||
                l.contains("on sale") || l.contains("discount") ||
                l.contains("₱") || l.contains("giveaway") || l.contains("free game") ||
                l.contains("free pc") || l.contains("epic games") || l.contains("itch.io") ||
                l.contains("indiegala") || l.contains("steam philippines") ||
                l.contains("steam deal") || l.contains("top seller") ||
                l.contains("project zomboid") || l.contains("spyro") -> ReplyTopicKind.DEALS

            l.contains("twitch") || l.contains("streamer") || l.contains("viewers") -> ReplyTopicKind.TWITCH

            l.contains("spotify") || l.contains("apple music") || l.contains("daily streams") ||
                l.contains("top songs") || l.contains("billboard") -> ReplyTopicKind.MUSIC

            l.contains("ign") || l.contains("pc gamer") || l.contains("dexerto") ||
                l.contains("witcher") || l.contains("silksong") || l.contains("baldur") ||
                l.contains("bioshock") || l.contains("steam charts") ||
                l.contains("game awards") || l.contains("witchfire") || l.contains("gaming") ||
                l.contains("esports") || l.contains("xbox") || l.contains("playstation") -> ReplyTopicKind.GAMING

            l.contains("degrees") || l.contains("°c") || l.contains("humidity") ||
                l.contains("clear sky") || l.contains("partly cloudy") || l.contains("forecast") ||
                l.contains("feels like") || l.contains("reaching a high of") -> ReplyTopicKind.WEATHER

            l.contains("bacolod") || l.contains("negros") || l.contains("philippines") ||
                l.contains("local front") || l.contains("local news") ||
                l.contains("provincial") || l.contains("capitol") || l.contains("city hall") ||
                l.contains("mayor") || l.contains("batang pinoy") || l.contains("mmff") ||
                l.contains("visayan") || l.contains("headline") || l.contains("code white") ||
                l.contains("authorities") -> ReplyTopicKind.NEWS

            l.contains("memory") || l.contains("remember") || l.contains("note") ||
                l.contains("timer") || l.contains("alarm") -> ReplyTopicKind.PERSONAL

            else -> ReplyTopicKind.GENERAL
        }
    }
}

@Composable
fun StructuredReplyStack(
    messageId: String,
    rawContent: String,
    isError: Boolean,
    messageTimestampMs: Long = 0L,
    toolTrace: List<ToolTraceEntry> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val parsed = remember(rawContent, isError) { AssistantReplyParser.parse(rawContent, isError) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        parsed.introLine?.let { intro ->
            Text(
                text = intro,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = FridayColors.AccentSoft,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }

        parsed.cards.forEachIndexed { idx, section ->
            var visible by remember(messageId, idx) { mutableStateOf(parsed.cards.size == 1) }
            LaunchedEffect(messageId, idx) {
                if (!visible) {
                    delay(idx * 55L)
                    visible = true
                }
            }

            val cardFooter = remember(section, messageTimestampMs, toolTrace) {
                buildCardFreshnessFooter(section, messageTimestampMs, toolTrace)
            }

            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(240)) + slideInVertically(tween(240)) { it / 6 },
            ) {
                TopicGlassCard(
                    section = section,
                    isError = isError,
                    showTopicHeader = parsed.cards.size > 1 && section.kind != ReplyTopicKind.GENERAL,
                    footerStamp = cardFooter,
                )
            }
        }

        parsed.closingQuestion?.let { q ->
            Text(
                text = q,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                color = FridayColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

internal fun buildCardFreshnessFooter(
    section: ReplyCardSection,
    messageTimestampMs: Long,
    toolTrace: List<ToolTraceEntry>,
): String? {
    val okTools = toolTrace.filter { it.status == "OK" || it.status == "CONFIRMED_OK" }
    val stamp = FreshnessTimeFormatter.formatShortDateAndTime(messageTimestampMs)

    // For note/reminder confirmations, surface the exact resolved calendar date & countdown right on the card!
    val hasNoteTool = okTools.any { it.toolName == "add_note" || it.toolName == "list_notes" }
    if (hasNoteTool || section.kind == ReplyTopicKind.PERSONAL) {
        val resolved = RelativeDateResolver.resolve(section.text)
        if (resolved != null) {
            val cd = RelativeDateResolver.formatCountdown(resolved.isoDate)
            val cdTag = if (cd.isNotBlank()) " · $cd" else ""
            return "Scheduled ${resolved.fullLabel()}$cdTag · Encrypted vault"
        }
        if (okTools.isNotEmpty() && stamp.isNotBlank()) {
            return "Encrypted local vault · $stamp"
        }
        return null
    }

    if (okTools.isEmpty()) return null

    // Ground every source badge strictly in tools that ACTUALLY executed on this turn (never "API" text)
    val fallbackSource = when {
        okTools.any { it.toolName == "music_charts" } -> buildMusicChartSourceLabel(okTools)
        okTools.any { it.toolName == "get_weather" } -> "Open-Meteo"
        okTools.any { it.toolName == "valorant_esports" } -> buildValorantSourceLabel(okTools)
        okTools.any { it.toolName == "gaming_community" } -> "Steam PH & GamerPower"
        okTools.any { it.toolName == "twitch_status" } -> "Twitch"
        okTools.any { it.toolName == "world_monitor" } -> "PH & Local News"
        okTools.any { it.toolName == "web_research" } -> "Web cross-check"
        else -> null
    }

    val sourceLabel = when (section.kind) {
        ReplyTopicKind.WEATHER -> if (okTools.any { it.toolName == "get_weather" }) "Open-Meteo" else fallbackSource
        ReplyTopicKind.VALORANT -> if (okTools.any { it.toolName == "valorant_esports" }) buildValorantSourceLabel(okTools) else fallbackSource
        ReplyTopicKind.DEALS -> if (okTools.any { it.toolName == "gaming_community" }) "Steam PH & GamerPower" else fallbackSource
        ReplyTopicKind.GAMING -> if (okTools.any { it.toolName == "gaming_community" }) "IGN · PC Gamer · Dexerto" else fallbackSource
        ReplyTopicKind.TWITCH -> if (okTools.any { it.toolName == "twitch_status" }) "Twitch" else fallbackSource
        ReplyTopicKind.MUSIC -> if (okTools.any { it.toolName == "music_charts" }) buildMusicChartSourceLabel(okTools) else fallbackSource
        ReplyTopicKind.NEWS -> if (okTools.any { it.toolName == "world_monitor" }) "PH & Local News" else fallbackSource
        ReplyTopicKind.GENERAL -> fallbackSource
        ReplyTopicKind.PERSONAL -> null
    } ?: return null

    return if (stamp.isNotBlank()) "$sourceLabel · Checked $stamp" else sourceLabel
}

private fun buildValorantSourceLabel(okTools: List<ToolTraceEntry>): String {
    val valPreview = okTools.firstOrNull { it.toolName == "valorant_esports" }?.outputPreview.orEmpty()
    val patchMatch = Regex("""released\s+([^\n]+?)\)(?:\n|$)""").find(valPreview)?.groupValues?.getOrNull(1)?.trim()
    return if (!patchMatch.isNullOrBlank()) "Riot & VLR.gg · Patch $patchMatch" else "Riot & VLR.gg"
}

private fun buildMusicChartSourceLabel(okTools: List<ToolTraceEntry>): String {
    val preview = okTools.firstOrNull { it.toolName == "music_charts" }?.outputPreview.orEmpty()
    val platform = if (preview.contains("Apple Music", ignoreCase = true)) "Apple Music" else "Spotify Charts"
    val dateMatch = Regex("""Chart date:\s*([^\n)]+)""").find(preview)?.groupValues?.getOrNull(1)?.trim()
    return if (!dateMatch.isNullOrBlank()) "$platform · $dateMatch" else platform
}

@Composable
private fun TopicGlassCard(
    section: ReplyCardSection,
    isError: Boolean,
    showTopicHeader: Boolean,
    footerStamp: String? = null,
) {
    val accent = when {
        isError -> FridayColors.Crimson
        section.kind == ReplyTopicKind.VALORANT -> Color(0xFFF472B6)
        section.kind == ReplyTopicKind.DEALS -> FridayColors.Emerald
        section.kind == ReplyTopicKind.GAMING -> FridayColors.Accent
        section.kind == ReplyTopicKind.TWITCH -> Color(0xFFC084FC)
        section.kind == ReplyTopicKind.MUSIC -> Color(0xFF1DB954)
        section.kind == ReplyTopicKind.WEATHER -> Color(0xFF7DD3FC)
        section.kind == ReplyTopicKind.NEWS -> FridayColors.AccentSoft
        section.kind == ReplyTopicKind.PERSONAL -> FridayColors.Accent
        else -> FridayColors.Accent
    }

    val icon: ImageVector? = when (section.kind) {
        ReplyTopicKind.VALORANT -> Icons.Default.SportsEsports
        ReplyTopicKind.DEALS -> Icons.Default.LocalOffer
        ReplyTopicKind.GAMING -> Icons.Default.SportsEsports
        ReplyTopicKind.TWITCH -> Icons.Default.LiveTv
        ReplyTopicKind.MUSIC -> Icons.Default.MusicNote
        ReplyTopicKind.WEATHER -> Icons.Default.WbSunny
        ReplyTopicKind.NEWS -> Icons.Default.Public
        ReplyTopicKind.PERSONAL -> Icons.Default.Bookmark
        ReplyTopicKind.GENERAL -> null
    }

    Surface(
        color = FridayColors.GlassFill,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = 0.8.dp,
            color = if (isError) FridayColors.Crimson.copy(alpha = 0.45f)
            else if (showTopicHeader) accent.copy(alpha = 0.28f)
            else FridayColors.HudBorder,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showTopicHeader && section.kind.badgeLabel.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        color = accent.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (icon != null) {
                                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                            }
                            Text(
                                text = section.kind.badgeLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.8.sp,
                                ),
                                color = accent,
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .width(3.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            brush = Brush.verticalGradient(
                                colors = listOf(accent, accent.copy(alpha = 0.35f)),
                            ),
                        ),
                )
                val formatted = remember(section.text) { formatAssistantRichText(section.text) }
                Text(
                    text = formatted,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 15.sp,
                        lineHeight = 23.sp,
                    ),
                    color = if (isError) FridayColors.Crimson else FridayColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
            }

            if (!footerStamp.isNullOrBlank() && !isError) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = FridayColors.HudBorder.copy(alpha = 0.42f),
                    modifier = Modifier.padding(top = 2.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = accent.copy(alpha = 0.58f),
                        modifier = Modifier.size(11.5.dp),
                    )
                    Text(
                        text = footerStamp,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            letterSpacing = 0.25.sp,
                        ),
                        color = FridayColors.TextSecondary.copy(alpha = 0.58f),
                    )
                }
            }
        }
    }
}

private val RICH_TOKEN_REGEX = Regex("""\*\*(.+?)\*\*|\*([^*\n]+?)\*""")
private val BULLET_LINE_REGEX = Regex("""(?m)^[\t ]*\*\s+""")

fun formatAssistantRichText(raw: String): AnnotatedString = buildAnnotatedString {
    val cleaned = BULLET_LINE_REGEX.replace(raw, "• ")
    var cursor = 0
    for (match in RICH_TOKEN_REGEX.findAll(cleaned)) {
        if (match.range.first > cursor) {
            append(cleaned.substring(cursor, match.range.first))
        }
        val bold = match.groups[1]?.value
        val italic = match.groups[2]?.value
        when {
            bold != null -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = FridayColors.AccentSoft)) { append(bold) }
            italic != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = FridayColors.Accent)) { append(italic) }
        }
        cursor = match.range.last + 1
    }
    if (cursor < cleaned.length) {
        append(cleaned.substring(cursor))
    }
}
