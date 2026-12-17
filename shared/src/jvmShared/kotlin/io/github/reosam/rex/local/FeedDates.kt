package io.github.reosam.rex.local

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * A feed's date as epoch milliseconds, or null when it can't be read. Takes RFC 822 dates as RSS uses
 * them (with or without the weekday, seconds or a four-digit year, and with named US zones) and ISO 8601
 * or RFC 3339 dates as Atom, JSON Feed and Dublin Core use them. A date with no zone is taken as UTC.
 */
internal fun parseDate(raw: String?): Long? {
    val s = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return null
    if (s.isEmpty()) return null
    return iso(s) ?: rfc822(s)
}

private fun iso(s: String): Long? {
    if (!s.first().isDigit()) return null
    val t = s.replace(' ', 'T').let { if (it.endsWith("UTC")) it.removeSuffix("UTC").trimEnd('T') + "Z" else it }
    runCatching { return OffsetDateTime.parse(t, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli() }
    // +0100 without a colon
    Regex("""^(.*[T\d])([+-])(\d{2})(\d{2})$""").find(t)?.let { m ->
        val (head, sign, hh, mm) = m.destructured
        runCatching { return OffsetDateTime.parse("$head$sign$hh:$mm").toInstant().toEpochMilli() }
    }
    runCatching { return LocalDateTime.parse(t, DateTimeFormatter.ISO_LOCAL_DATE_TIME).toInstant(ZoneOffset.UTC).toEpochMilli() }
    runCatching { return LocalDate.parse(t.take(10)).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }
    return null
}

private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

private val zones = mapOf(
    "GMT" to 0, "UT" to 0, "UTC" to 0, "Z" to 0,
    "EST" to -5 * 60, "EDT" to -4 * 60, "CST" to -6 * 60, "CDT" to -5 * 60,
    "MST" to -7 * 60, "MDT" to -6 * 60, "PST" to -8 * 60, "PDT" to -7 * 60,
    "BST" to 60, "CET" to 60, "CEST" to 120, "IST" to 330, "JST" to 540, "AEST" to 600,
)

private val rfc = Regex(
    """^(?:[A-Za-z]+,?\s*)?(\d{1,2})[\s-]+([A-Za-z]+)\.?[\s-]+(\d{2,4})(?:[\sT]+(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?)?\s*([A-Za-z]+|[+-]\d{2}:?\d{2})?"""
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
        LocalDateTime.of(year, month, d.toInt(), hh.ifEmpty { "0" }.toInt(), mi.ifEmpty { "0" }.toInt(), ss.ifEmpty { "0" }.toInt())
            .toInstant(ZoneOffset.ofTotalSeconds(offsetMinutes * 60)).toEpochMilli()
    }.getOrNull()
}
