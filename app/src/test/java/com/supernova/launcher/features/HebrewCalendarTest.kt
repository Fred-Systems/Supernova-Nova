package com.supernova.launcher.features

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class HebrewCalendarTest {

    // Known dates: Rosh Hashana and Passover of recent years.
    @Test
    fun `known Hebrew dates`() {
        assertEquals("1 Tishrei 5784", HebrewCalendar.from(LocalDate.of(2023, 9, 16)).toString())
        assertEquals("15 Nisan 5784", HebrewCalendar.from(LocalDate.of(2024, 4, 23)).toString())
        assertEquals("1 Tishrei 5785", HebrewCalendar.from(LocalDate.of(2024, 10, 3)).toString())
        assertEquals("15 Nisan 5785", HebrewCalendar.from(LocalDate.of(2025, 4, 13)).toString())
        assertEquals("1 Tishrei 5786", HebrewCalendar.from(LocalDate.of(2025, 9, 23)).toString())
        assertEquals("15 Nisan 5786", HebrewCalendar.from(LocalDate.of(2026, 4, 2)).toString())
        assertEquals("1 Tishrei 5787", HebrewCalendar.from(LocalDate.of(2026, 9, 12)).toString())
        assertEquals("6 Teves 5787", HebrewCalendar.from(LocalDate.of(2026, 12, 16)).toString())
    }

    @Test
    fun `leap years have Adar I and II`() {
        // 5784 is a leap year: Adar I 1 falls in February 2024.
        assertEquals("1 Adar I 5784", HebrewCalendar.from(LocalDate.of(2024, 2, 10)).toString())
        assertEquals("1 Adar II 5784", HebrewCalendar.from(LocalDate.of(2024, 3, 11)).toString())
    }
}
