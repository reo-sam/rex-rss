package io.github.reosam.rex.local

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant

/**
 * A feed's date as epoch milliseconds, or null when it can't be read. Takes RFC 822 dates as RSS uses
 * them (with or without the weekday, seconds or a four-digit year, and with named US zones) and ISO 8601
 * or RFC 3339 dates as Atom, JSON Feed and Dublin Core use them. A date with no zone is taken as UTC.
 */
internal fun parseDate(raw: String?): Long? {
    val s = raw?.trim()?.replace(spaces, " ") ?: return null
    if (s.isEmpty()) return null
    return iso(s) ?: rfc822(s)
}

// Written out rather than \s and \d, so every platform's regular expressions read them the same way
private val spaces = Regex("[ \\t\\n\\u000B\\f\\r]+")

private fun iso(s: String): Long? {
    if (!s.first().isDigit()) return null
    val t = s.replace(' ', 'T').let { if (it.endsWith("UTC")) it.removeSuffix("UTC").trimEnd('T') + "Z" else it }
    IsoText(t).offsetDateTime()?.let { return it }
    // +0100 without a colon
    Regex("""^(.*[T0-9])([+-])([0-9]{2})([0-9]{2})$""").find(t)?.let { m ->
        val (head, sign, hh, mm) = m.destructured
        IsoText("$head$sign$hh:$mm").offsetDateTime()?.let { return it }
    }
    IsoText(t).localDateTime()?.let { return it }
    IsoText(t.take(10)).localDate()?.let { return it }
    return null
}

/**
 * Reads ISO 8601 text strictly, the way java.time's ISO_OFFSET_DATE_TIME, ISO_LOCAL_DATE_TIME and
 * ISO_LOCAL_DATE read it: a four-digit year, two-digit month, day, hour and minute, optional seconds and
 * a fraction of up to nine digits after them, T and Z in either case, an offset of +HH, +HH:MM or +HH:MM:SS up
 * to 18 hours, nothing left over, and a date and time that exist.
 */
private class IsoText(private val s: String) {
    private var i = 0

    fun offsetDateTime(): Long? {
        val local = dateTime() ?: return null
        val offset = offsetSeconds() ?: return null
        if (i != s.length) return null
        return instant(local, offset)
    }

    fun localDateTime(): Long? {
        val local = dateTime() ?: return null
        if (i != s.length) return null
        return instant(local, 0)
    }

    fun localDate(): Long? {
        val date = date() ?: return null
        if (i != s.length) return null
        return instant(LocalDateTime(date.year, date.month, date.day, 0, 0), 0)
    }

    private fun instant(local: LocalDateTime, offsetSeconds: Int): Long? =
        runCatching { local.toInstant(UtcOffset(seconds = offsetSeconds)).toEpochMilliseconds() }.getOrNull()

    private fun date(): LocalDate? {
        val year = digits(4) ?: return null
        if (!char('-')) return null
        val month = digits(2) ?: return null
        if (!char('-')) return null
        val day = digits(2) ?: return null
        return runCatching { LocalDate(year, month, day) }.getOrNull()
    }

    private fun dateTime(): LocalDateTime? {
        val date = date() ?: return null
        if (!char('T', ignoreCase = true)) return null
        val hour = digits(2) ?: return null
        if (!char(':')) return null
        val minute = digits(2) ?: return null
        var second = 0
        var nanos = 0
        if (peek(':')) {
            val back = i
            i++
            val ss = digits(2)
            if (ss == null) i = back else {
                second = ss
                if (char('.')) {
                    var n = 0
                    var width = 0
                    while (width < 9 && i < s.length && s[i] in '0'..'9') {
                        n = n * 10 + (s[i] - '0'); i++; width++
                    }
                    repeat(9 - width) { n *= 10 }
                    nanos = n
                }
            }
        }
        return runCatching { LocalDateTime(date.year, date.month, date.day, hour, minute, second, nanos) }.getOrNull()
    }

    /** Z, or +HH:MM with optional :SS, in seconds; null when absent or out of range. */
    private fun offsetSeconds(): Int? {
        if (char('Z', ignoreCase = true)) return 0
        if (i >= s.length) return null
        val sign = when (s[i]) { '+' -> 1; '-' -> -1; else -> return null }
        i++
        val hh = digits(2) ?: return null
        // java.time takes +HH alone too, and seconds only after minutes
        var mm = 0
        var ss = 0
        if (peek(':')) {
            val back = i
            i++
            val min = digits(2)
            if (min == null) i = back else {
                mm = min
                if (peek(':')) {
                    val back2 = i
                    i++
                    val sec = digits(2)
                    if (sec == null) i = back2 else ss = sec
                }
            }
        }
        if (hh > 23 || mm > 59 || ss > 59) return null
        val total = hh * 3600 + mm * 60 + ss
        return if (total > 18 * 3600) null else sign * total
    }

    private fun peek(c: Char) = i < s.length && s[i] == c

    private fun char(c: Char, ignoreCase: Boolean = false): Boolean {
        if (i < s.length && s[i].equals(c, ignoreCase)) { i++; return true }
        return false
    }

    private fun digits(n: Int): Int? {
        if (i + n > s.length) return null
        var v = 0
        for (k in i until i + n) {
            val c = s[k]
            if (c !in '0'..'9') return null
            v = v * 10 + (c - '0')
        }
        i += n
        return v
    }
}

private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

private val zones = mapOf(
    "GMT" to 0, "UT" to 0, "UTC" to 0, "Z" to 0,
    "EST" to -5 * 60, "EDT" to -4 * 60, "CST" to -6 * 60, "CDT" to -5 * 60,
    "MST" to -7 * 60, "MDT" to -6 * 60, "PST" to -8 * 60, "PDT" to -7 * 60,
    "BST" to 60, "CET" to 60, "CEST" to 120, "IST" to 330, "JST" to 540, "AEST" to 600,
)

private const val S = "[ \\t\\n\\u000B\\f\\r]"

private val rfc = Regex(
    """^(?:[A-Za-z]+,?$S*)?([0-9]{1,2})(?:$S|-)+([A-Za-z]+)\.?(?:$S|-)+([0-9]{2,4})(?:(?:$S|T)+([0-9]{1,2}):([0-9]{2})(?::([0-9]{2}))?(?:\.[0-9]+)?)?$S*([A-Za-z]+|[+-][0-9]{2}:?[0-9]{2})?"""
)

private fun rfc822(s: String): Long? {
    val m = rfc.find(s) ?: return null
    val (d, mon, y, hh, mi, ss, zone) = m.destructured
    val month = months.indexOf(mon.take(3).lowercase()).takeIf { it >= 0 }?.plus(1) ?: return null
    var year = y.toInt()
    if (y.length == 2) year += if (year < 50) 2000 else 1900
    val offsetMinutes = when {
        zone.isEmpty() -> 0
        zone[0] == '+' || zone[0] == '-' -> {
            val digits = zone.drop(1).replace(":", "")
            val minutes = digits.take(2).toInt() * 60 + digits.drop(2).toInt()
            if (zone[0] == '-') -minutes else minutes
        }
        else -> zones[zone.uppercase()] ?: 0
    }
    return runCatching {
        LocalDateTime(year, month, d.toInt(), hh.ifEmpty { "0" }.toInt(), mi.ifEmpty { "0" }.toInt(), ss.ifEmpty { "0" }.toInt())
            .toInstant(UtcOffset(seconds = offsetMinutes * 60)).toEpochMilliseconds()
    }.getOrNull()
}
