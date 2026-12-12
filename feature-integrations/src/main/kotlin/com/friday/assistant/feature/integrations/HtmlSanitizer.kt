package com.friday.assistant.feature.integrations

/**
 * Shared RSS/HTML text sanitizer and word-boundary truncator for news, gaming, and research feeds.
 * Decodes named, decimal (e.g. `&#8230;`, `&#8217;`), and hexadecimal (`&#x2019;`) HTML entities,
 * strips WordPress RSS boilerplate trailers, and avoids slicing mid-word.
 */
internal object HtmlSanitizer {
    private val SCRIPT_STYLE_REGEX = Regex("(?is)<(script|style)\\b[^>]*>.*?</\\1>")
    private val HTML_TAG_REGEX = Regex("<[^>]*>")
    private val DECIMAL_ENTITY_REGEX = Regex("&#(\\d+);")
    private val HEX_ENTITY_REGEX = Regex("&#[xX]([0-9a-fA-F]+);")
    private val WORDPRESS_TRAILER_REGEX = Regex("(?i)\\s*The post\\b.*?\\bappeared first on\\b.*$")
    private val MULTISPACE_REGEX = Regex("\\s+")

    fun cleanHtml(raw: String): String {
        if (raw.isBlank()) return ""
        var text = SCRIPT_STYLE_REGEX.replace(raw, " ")
        text = HTML_TAG_REGEX.replace(text, " ")
        // Unwrap double-encoded entities first (e.g. &amp;#8230; -> &#8230;)
        text = text.replace("&amp;", "&")
        text = DECIMAL_ENTITY_REGEX.replace(text) { match ->
            val cp = match.groupValues[1].toIntOrNull() ?: return@replace ""
            decodeCodePoint(cp)
        }
        text = HEX_ENTITY_REGEX.replace(text) { match ->
            val cp = match.groupValues[1].toIntOrNull(16) ?: return@replace ""
            decodeCodePoint(cp)
        }
        text = text
            .replace("&nbsp;", " ")
            .replace("&hellip;", "…")
            .replace("&rsquo;", "'")
            .replace("&lsquo;", "'")
            .replace("&ldquo;", "\"")
            .replace("&rdquo;", "\"")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&middot;", "·")
            .replace("&bull;", "•")
            .replace("[…]", "…")
            .replace("[...]", "…")
        text = WORDPRESS_TRAILER_REGEX.replace(text, "")
        return MULTISPACE_REGEX.replace(text, " ").trim()
    }

    fun truncateCleanly(text: String, maxChars: Int): String {
        val trimmed = text.trim()
        if (maxChars <= 1 || trimmed.length <= maxChars) return trimmed
        val slice = trimmed.substring(0, maxChars)
        val lastSpace = slice.lastIndexOf(' ')
        val base = if (lastSpace >= (maxChars * 0.55).toInt()) {
            slice.substring(0, lastSpace)
        } else {
            slice
        }.trimEnd(' ', ',', ';', ':', '-', '–', '—', '.', '…')
        return if (base.isEmpty()) trimmed.take(maxChars) else "$base…"
    }

    private fun decodeCodePoint(cp: Int): String = when {
        cp == 0xA0 -> " "
        cp < 0x20 || cp in 0xD800..0xDFFF || cp > 0x10FFFF -> ""
        else -> runCatching { String(Character.toChars(cp)) }.getOrDefault("")
    }
}
