package io.github.reosam.rex.local

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Feed dates moved from java.time to kotlinx-datetime in common code (M6). The java.time version stays
 * here as the reference, and the common one must give the same answer for every shape of date written
 * out below, valid or not.
 */
class FeedDatesTest {
    @Test
    fun commonDatesMatchJavaTime() {
        val inputs = isoShapes() + rfcShapes() + odd
        var differ = 0
        val shown = mutableListOf<String>()
        for (s in inputs) {
            val want = javaParseDate(s)
            val got = parseDate(s)
            if (want != got) { differ++; if (shown.size < 60) shown += "\"$s\": java.time $want, common $got" }
        }
        println("FeedDatesTest: ${inputs.size} dates, $differ differ")
        assertEquals(emptyList(), shown, "dates that differ from java.time")
    }

    private fun isoShapes(): List<String> {
        val dates = listOf("2026-12-18", "2024-02-29", "2023-02-29", "2026-02-30", "2026-13-01", "2026-00-10", "2026-12-00",
            "2026-12-32", "2026-04-31", "0000-01-01", "1969-12-31", "1970-01-01", "9999-12-31", "26-12-18", "20261-12-18",
            "2026-1-18", "2026-12-1", "2026/12/18", "20261218")
        val seps = listOf("T", "t", " ", "", "TT", "_")
        val times = listOf("00:00", "23:59", "24:00", "12:60", "7:05", "07:05", "07:05:09", "07:05:60", "07:05:9",
            "07:05:09.", "07:05:09.1", "07:05:09.123", "07:05:09.123456", "07:05:09.123456789", "07:05:09.1234567891",
            "07:05:09,5", "07:05.5", "07:05:", "07", "0705", "07:05:09:")
        val zones = listOf("", "Z", "z", "UTC", " UTC", "+00:00", "-00:00", "+05:30", "-08:00", "+0530", "-0800", "+05",
            "+5:30", "+05:3", "+18:00", "-18:00", "+18:01", "+19:00", "+23:59", "+24:00", "+05:60", "+05:30:15",
            "+05:30:", "+05:30:1", "+05:30:60", "+0530:15", "GMT", "Z ", "ZZ", "+05:30Z", " +05:30")
        val out = mutableListOf<String>()
        for (d in dates) {
            out += d
            for (sep in seps) for (t in times) for (z in zones) out += "$d$sep$t$z"
        }
        return out
    }

    private fun rfcShapes(): List<String> {
        val days = listOf("", "Fri, ", "Friday, ", "Fri ", "fri,")
        val dms = listOf("18 Dec 2026", "8 Dec 2026", "18 December 2026", "18 Dec. 2026", "18-Dec-2026", "18 Dec 26",
            "18 Dec 99", "18 Dec 49", "18 Dec 50", "31 Feb 2026", "29 Feb 2024", "32 Dec 2026", "18 Foo 2026", "18 Dec 202")
        val times = listOf("", " 07:05", " 07:05:09", " 7:05:09", " 24:00:00", " 07:60", " 07:05:61", " 07:05:09.123",
            "T07:05:09")
        val zones = listOf("", " GMT", " UT", " Z", " EST", " edt", " PST", " IST", " AEST", " XYZ", " +0000", " -0500",
            " +05:30", " +1800", " +1801", " +2400", " -9999", "+0100")
        val out = mutableListOf<String>()
        for (d in days) for (dm in dms) for (t in times) for (z in zones) out += "$d$dm$t$z"
        return out
    }

    private val odd = listOf("", " ", "\t\n", "now", "2026", "2026-12", "2026-12-18garbage", "  2026-12-18T07:05:09Z  ",
        "2026-12-18\tT07:05Z", "2026-12-18\n07:05Z", "2026-12-18  07:05Z", "\u0662\u0660\u0662\u0666-12-18",
        "2026-12-18T07:05:09+05:30[Asia/Kolkata]", "Fri, 18 Dec 2026 07:05:09 GMT trailing", "1 Jan 1970", "-2026-12-18")
}

// The java.time version as it was before M6, kept as the reference

fun javaParseDate(raw: String?): Long? {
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
