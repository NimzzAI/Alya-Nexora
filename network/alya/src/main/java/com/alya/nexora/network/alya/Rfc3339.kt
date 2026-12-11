package com.alya.nexora.network.alya

private val RFC3339 =
    Regex("""^(\d{4})-(\d{2})-(\d{2})[Tt](\d{2}):(\d{2}):(\d{2})(?:\.\d+)?([Zz]|[+-]\d{2}:\d{2})$""")

internal fun parseRfc3339Seconds(value: String): Long? {
    val match = RFC3339.matchEntire(value.trim()) ?: return null
    val (year, month, day, hour, minute, second, zone) = match.destructured
    val days = daysFromCivil(year.toInt(), month.toInt(), day.toInt())
    var seconds = days * 86400L + hour.toInt() * 3600L + minute.toInt() * 60L + second.toInt()
    if (zone != "Z" && zone != "z") {
        val sign = if (zone[0] == '-') -1 else 1
        val offsetHours = zone.substring(1, 3).toInt()
        val offsetMinutes = zone.substring(4, 6).toInt()
        seconds -= sign * (offsetHours * 3600L + offsetMinutes * 60L)
    }
    return seconds
}

private fun daysFromCivil(yearIn: Int, month: Int, day: Int): Long {
    val year = if (month <= 2) yearIn - 1 else yearIn
    val era = (if (year >= 0) year else year - 399) / 400
    val yearOfEra = year - era * 400
    val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
    val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
    return era * 146097L + dayOfEra - 719468L
}
