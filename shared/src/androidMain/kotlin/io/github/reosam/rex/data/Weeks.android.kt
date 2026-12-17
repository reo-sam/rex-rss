package io.github.reosam.rex.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

private fun zone(zoneId: String?): ZoneId = zoneId?.let(ZoneId::of) ?: ZoneId.systemDefault()

actual fun weekStartOf(epochMillis: Long, zoneId: String?): Long {
    val z = zone(zoneId)
    val monday = Instant.ofEpochMilli(epochMillis).atZone(z).toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return monday.atStartOfDay(z).toInstant().toEpochMilli()
}

actual fun addWeeks(weekStart: Long, weeks: Int, zoneId: String?): Long {
    val z = zone(zoneId)
    return Instant.ofEpochMilli(weekStart).atZone(z).toLocalDate().plusWeeks(weeks.toLong())
        .atStartOfDay(z).toInstant().toEpochMilli()
}

actual fun localDate(epochMillis: Long, zoneId: String?): Triple<Int, Int, Int> {
    val d = Instant.ofEpochMilli(epochMillis).atZone(zone(zoneId)).toLocalDate()
    return Triple(d.year, d.monthValue, d.dayOfMonth)
}

actual fun monthStartOf(epochMillis: Long, zoneId: String?): Long {
    val z = zone(zoneId)
    return Instant.ofEpochMilli(epochMillis).atZone(z).toLocalDate().withDayOfMonth(1)
        .atStartOfDay(z).toInstant().toEpochMilli()
}

actual fun addMonths(monthStart: Long, months: Int, zoneId: String?): Long {
    val z = zone(zoneId)
    return Instant.ofEpochMilli(monthStart).atZone(z).toLocalDate().withDayOfMonth(1).plusMonths(months.toLong())
        .atStartOfDay(z).toInstant().toEpochMilli()
}
