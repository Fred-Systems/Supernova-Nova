package com.supernova.launcher.features

import java.time.LocalDate

// The Hebrew date, calculated on the device (Dershowitz and Reingold's
// arithmetic calendar): no network and no table to go stale. Verified
// against known dates (Rosh Hashana and Passover 5784-5787, Adar I/II 5784).
object HebrewCalendar {

    // Days from the epoch day (1970-01-01 = 0) of 1 Tishrei of year 1.
    private const val EPOCH = -2092590L
    private const val PARTS_PER_DAY = 25920L

    fun isLeap(year: Long): Boolean = (7 * year + 1) % 19L < 7

    // Months elapsed since the epoch, to the start of `year`.
    private fun monthsElapsed(year: Long): Long = (235 * year - 234) / 19

    // Days from the epoch to 1 Tishrei of `year`, postponements included.
    private fun newYear(year: Long): Long {
        val months = monthsElapsed(year)
        val parts = 12084 + 13753 * months
        val day = 29 * months + parts / PARTS_PER_DAY
        return EPOCH + day + if ((3 * (day + 1)) % 7L < 3L) 1 else 0
    }

    private fun yearLength(year: Long): Long = newYear(year + 1) - newYear(year)

    private fun lastDayOfMonth(month: Int, year: Long): Int = when {
        month in intArrayOf(2, 4, 6, 10, 13) -> 29
        month == 12 && !isLeap(year) -> 29
        // Cheshvan is short in a common year of 353/363... days, Kislev in a
        // short one: the year length's last digit says which.
        month == 8 && yearLength(year) % 10L != 5L -> 29
        month == 9 && yearLength(year) % 10L == 3L -> 29
        else -> 30
    }

    private fun monthOrder(year: Long): List<Int> =
        if (isLeap(year)) listOf(7, 8, 9, 10, 11, 12, 13, 1, 2, 3, 4, 5, 6)
        else listOf(7, 8, 9, 10, 11, 12, 1, 2, 3, 4, 5, 6)

    fun monthName(month: Int, year: Long): String = when (month) {
        7 -> "Tishrei"
        8 -> "Cheshvan"
        9 -> "Kislev"
        10 -> "Teves"
        11 -> "Shevat"
        12 -> if (isLeap(year)) "Adar I" else "Adar"
        13 -> "Adar II"
        1 -> "Nisan"
        2 -> "Iyar"
        3 -> "Sivan"
        4 -> "Tammuz"
        5 -> "Av"
        else -> "Elul"
    }

    data class HebrewDate(val year: Long, val month: Int, val day: Int) {
        val monthName: String get() = HebrewCalendar.monthName(month, year)
        override fun toString(): String = "$day $monthName $year"
    }

    fun from(epochDay: Long): HebrewDate {
        // A close year, then correct it (a Hebrew year is 353-385 days).
        var year = (epochDay - EPOCH) * 19 / 6940 + 1
        while (epochDay < newYear(year)) year--
        while (epochDay >= newYear(year + 1)) year++
        var dayOfYear = epochDay - newYear(year)
        for (month in monthOrder(year)) {
            val length = lastDayOfMonth(month, year)
            if (dayOfYear < length) return HebrewDate(year, month, (dayOfYear + 1).toInt())
            dayOfYear -= length
        }
        return HebrewDate(year, 6, 29)
    }

    fun from(date: LocalDate): HebrewDate = from(date.toEpochDay())

    // "6 Teves 5787", for a widget line.
    fun format(date: java.util.Date = java.util.Date()): String = runCatching {
        from(date.toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDate()).toString()
    }.getOrDefault("")
}
