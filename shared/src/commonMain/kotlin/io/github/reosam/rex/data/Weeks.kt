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

/** The 1st of the month at 00:00 for the month holding [epochMillis], in the zone. */
expect fun monthStartOf(epochMillis: Long, zoneId: String?): Long

/** The 1st 00:00 [months] months after (or before, when negative) the month starting at [monthStart]. */
expect fun addMonths(monthStart: Long, months: Int, zoneId: String?): Long

/** How often a Digest issue comes out. Fortnights are counted from Monday 1 January 2024, so they stay put. */
enum class DigestPeriod(val key: String, val label: String, val thisIssue: String) {
    Weekly("weekly", "Weekly", "this week"),
    Fortnightly("fortnightly", "Every two weeks", "these two weeks"),
    Monthly("monthly", "Monthly", "this month");

    companion object {
        fun decode(key: String?): DigestPeriod = entries.firstOrNull { it.key == key } ?: Weekly
    }
}

/** The start of the issue holding [epochMillis]: a Monday, every other Monday, or the 1st of a month. */
fun issueStartOf(epochMillis: Long, period: DigestPeriod, zoneId: String?): Long = when (period) {
    DigestPeriod.Weekly -> weekStartOf(epochMillis, zoneId)
    DigestPeriod.Fortnightly -> {
        val monday = weekStartOf(epochMillis, zoneId)
        val (y, m, d) = localDate(monday, zoneId)
        val weeks = (daysFromCivil(y, m, d) - daysFromCivil(2024, 1, 1)) / 7
        if (weeks.mod(2L) == 0L) monday else addWeeks(monday, -1, zoneId)
    }
    DigestPeriod.Monthly -> monthStartOf(epochMillis, zoneId)
}

/** The issue start [n] issues after (or before) the issue starting at [issueStart]. */
fun addIssues(issueStart: Long, n: Int, period: DigestPeriod, zoneId: String?): Long = when (period) {
    DigestPeriod.Weekly -> addWeeks(issueStart, n, zoneId)
    DigestPeriod.Fortnightly -> addWeeks(issueStart, 2 * n, zoneId)
    DigestPeriod.Monthly -> addMonths(issueStart, n, zoneId)
}

/** "8 to 14 Dec", "8 to 21 Dec" or "December 2026": the dates an issue covers. */
fun issueLabel(issueStart: Long, period: DigestPeriod, zoneId: String?): String {
    if (period == DigestPeriod.Monthly) {
        val (y, m, _) = localDate(issueStart, zoneId)
        return "${fullMonths[m - 1]} $y"
    }
    val (_, m1, d1) = localDate(issueStart, zoneId)
    val (_, m2, d2) = localDate(addIssues(issueStart, 1, period, zoneId) - 1, zoneId)
    return if (m1 == m2) "$d1 to $d2 ${months[m2 - 1]}" else "$d1 ${months[m1 - 1]} to $d2 ${months[m2 - 1]}"
}

/** Days since 1970-01-01 of a calendar date (Howard Hinnant's days_from_civil). */
private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    val y = (if (month <= 2) year - 1 else year).toLong()
    val era = y.floorDiv(400L)
    val yoe = y - era * 400
    val mp = (month + 9) % 12
    val doy = (153 * mp + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097 + doe - 719468
}

private val fullMonths = listOf("January", "February", "March", "April", "May", "June", "July", "August",
    "September", "October", "November", "December")

private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "Dec" for 12. */
fun shortMonth(month: Int): String = months[month - 1]

/** "8 to 14 Dec" or "29 Dec to 4 Jan": the week's Monday and Sunday. */
fun weekLabel(weekStart: Long, zoneId: String?): String {
    val (_, m1, d1) = localDate(weekStart, zoneId)
    val (_, m2, d2) = localDate(addWeeks(weekStart, 1, zoneId) - 1, zoneId)
    return if (m1 == m2) "$d1 to $d2 ${months[m2 - 1]}" else "$d1 ${months[m1 - 1]} to $d2 ${months[m2 - 1]}"
}
