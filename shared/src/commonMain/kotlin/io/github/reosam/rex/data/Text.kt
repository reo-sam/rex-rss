package io.github.reosam.rex.data

private val tag = Regex("<[^>]*>")
private val entity = Regex("&[#a-zA-Z0-9]+;")
private val space = Regex("\\s+")

/** Rough word count of an HTML body: tags and entities removed, words split on whitespace. */
fun wordCount(html: String): Int {
    if (html.isEmpty()) return 0
    val text = html.replace(tag, " ").replace(entity, " ").trim()
    if (text.isEmpty()) return 0
    return text.split(space).count { it.any(Char::isLetterOrDigit) }
}

/**
 * Minutes to read [words], rounded to the nearest minute (half a minute rounds up). 238 words a minute is
 * the average adult silent-reading rate for non-fiction: Brysbaert M. (2019), "How many words do we read
 * per minute? A review and meta-analysis of reading rate", Journal of Memory and Language 109, 104047.
 */
fun readingMinutes(words: Long): Long = if (words <= 0) 0 else (words + WORDS_PER_MINUTE / 2) / WORDS_PER_MINUTE

private const val WORDS_PER_MINUTE = 238L

/** Posts shorter than this many minutes show no reading time: only long posts do. */
const val LONG_READ_MINUTES = 10L

/** "14 min" for a post of [words] that takes [LONG_READ_MINUTES] or more to read; null for a shorter one. */
fun readingTimeLabel(words: Long): String? =
    readingMinutes(words).takeIf { it >= LONG_READ_MINUTES }?.let { "$it min" }

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

/** A post's age the way Home shows it: 5m, 3h, 4d, 2w, 5mo, 2y. */
fun ageLabel(nowMillis: Long, thenMillis: Long): String {
    val age = (nowMillis - thenMillis).coerceAtLeast(0)
    return when {
        age < HOUR -> "${(age / MINUTE).coerceAtLeast(1)}m"
        age < DAY -> "${age / HOUR}h"
        age < 7 * DAY -> "${age / DAY}d"
        age < 60 * DAY -> "${age / (7 * DAY)}w"
        age < 365 * DAY -> "${age / (30 * DAY)}mo"
        else -> "${age / (365 * DAY)}y"
    }
}

/** How long ago, in words: just now, 2 minutes ago, 1 hour ago, 3 days ago. */
fun agoInWords(nowMillis: Long, thenMillis: Long): String {
    val age = (nowMillis - thenMillis).coerceAtLeast(0)
    fun said(n: Long, unit: String) = if (n == 1L) "1 $unit ago" else "$n ${unit}s ago"
    return when {
        age < MINUTE -> "just now"
        age < HOUR -> said(age / MINUTE, "minute")
        age < DAY -> said(age / HOUR, "hour")
        else -> said(age / DAY, "day")
    }
}

private val inlineTag = Regex(
    """</?(a|abbr|b|big|br|cite|del|em|font|i|ins|mark|q|s|small|span|strike|strong|sub|sup|u|wbr)\b[^<>]*>""",
    RegexOption.IGNORE_CASE,
)

/**
 * A post title with inline formatting tags taken out. Some feeds send HTML in titles, as Google Alerts puts
 * `<b>` round the search term, and Miniflux passes it on as it is. Only tags that format text go; other
 * angle brackets stay, so "Why <details> is useful" keeps its tag name. A line break becomes a space.
 */
fun withoutInlineTags(title: String): String {
    if ('<' !in title) return title
    return title.replace(inlineTag) { if (it.groupValues[1].lowercase() == "br") " " else "" }
        .replace(Regex("\\s+"), " ").trim()
}
