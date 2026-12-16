package io.github.reosam.rex.data

/**
 * Digest weeks run Monday 00:00 to Sunday 23:59 in the phone's time zone. [zoneId] null means the
 * phone's own zone; tests pass one. Daylight saving is handled by the platform's time zone rules.
 */
expect fun weekStartOf(epochMillis: Long, zoneId: String?): Long

/** The Monday 00:00 [weeks] weeks after (or before, when negative) the week starting at [weekStart]. */
expect fun addWeeks(weekStart: Long, weeks: Int, zoneId: String?): Long

/** Year, month (1 to 12) and day of month of [epochMillis] in the zone. */
expect fun localDate(epochMillis: Long, zoneId: String?): Triple<Int, Int, Int>

private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "8 to 14 Dec" or "29 Dec to 4 Jan": the week's Monday and Sunday. */
fun weekLabel(weekStart: Long, zoneId: String?): String {
    val (_, m1, d1) = localDate(weekStart, zoneId)
    val (_, m2, d2) = localDate(addWeeks(weekStart, 1, zoneId) - 1, zoneId)
    return if (m1 == m2) "$d1 to $d2 ${months[m2 - 1]}" else "$d1 ${months[m1 - 1]} to $d2 ${months[m2 - 1]}"
}
