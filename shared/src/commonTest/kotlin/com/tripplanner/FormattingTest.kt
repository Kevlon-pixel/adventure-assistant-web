package com.tripplanner

import com.tripplanner.data.routeKey
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.TravelProfile
import com.tripplanner.ui.formatDateRange
import com.tripplanner.ui.formatDistance
import com.tripplanner.ui.formatDuration
import com.tripplanner.ui.formatTime
import com.tripplanner.ui.pickerMillisToDate
import com.tripplanner.ui.placesCount
import com.tripplanner.ui.toPickerMillis
import com.tripplanner.ui.tripDays
import com.tripplanner.ui.weekdayDayMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

class FormattingTest {
    @Test
    fun dateRangeIsCompact() {
        assertEquals("1 мая 2027", formatDateRange(LocalDate(2027, 5, 1), LocalDate(2027, 5, 1)))
        assertEquals("1–3 мая 2027", formatDateRange(LocalDate(2027, 5, 1), LocalDate(2027, 5, 3)))
        assertEquals("30 апреля – 2 мая 2027", formatDateRange(LocalDate(2027, 4, 30), LocalDate(2027, 5, 2)))
        assertEquals(
            "30 декабря 2027 – 2 января 2028",
            formatDateRange(LocalDate(2027, 12, 30), LocalDate(2028, 1, 2)),
        )
    }

    @Test
    fun weekdayIsRussian() {
        // 1 мая 2027 года — суббота.
        assertEquals("сб, 1 мая", LocalDate(2027, 5, 1).weekdayDayMonth())
    }

    @Test
    fun tripDaysCoverBothEnds() {
        val days = tripDays(LocalDate(2027, 4, 30), LocalDate(2027, 5, 2))
        assertEquals(listOf(LocalDate(2027, 4, 30), LocalDate(2027, 5, 1), LocalDate(2027, 5, 2)), days)
        assertEquals(1, tripDays(LocalDate(2027, 5, 1), LocalDate(2027, 5, 1)).size)
    }

    @Test
    fun pickerMillisRoundTrip() {
        val date = LocalDate(2027, 5, 1)
        assertEquals(date, pickerMillisToDate(date.toPickerMillis()))
    }

    @Test
    fun durationAndTime() {
        assertEquals("45 мин", formatDuration(45))
        assertEquals("2 ч", formatDuration(120))
        assertEquals("1 ч 30 мин", formatDuration(90))
        assertEquals("10:30", formatTime(LocalTime(10, 30)))
        assertEquals("09:05", formatTime(LocalTime(9, 5, 40)))
    }

    @Test
    fun distance() {
        assertEquals("850 м", formatDistance(850.4))
        assertEquals("2,5 км", formatDistance(2523.3))
        assertEquals("52 км", formatDistance(51_996.0))
        assertEquals("120 км", formatDistance(120_340.0))
    }

    @Test
    fun placesCountDeclension() {
        assertEquals("1 место", placesCount(1))
        assertEquals("3 места", placesCount(3))
        assertEquals("5 мест", placesCount(5))
        assertEquals("11 мест", placesCount(11))
        assertEquals("21 место", placesCount(21))
        assertEquals("112 мест", placesCount(112))
    }

    @Test
    fun routeKeyDependsOnProfileOrderAndRoundedCoordinates() {
        val a = GeoPoint(54.70650, 20.51200)
        val b = GeoPoint(54.72200, 20.52260)
        val key = routeKey(TravelProfile.Foot, listOf(a, b))
        // Сдвиг меньше метра даёт тот же маршрут.
        assertEquals(key, routeKey(TravelProfile.Foot, listOf(GeoPoint(54.706501, 20.512001), b)))
        assertNotEquals(key, routeKey(TravelProfile.Car, listOf(a, b)))
        assertNotEquals(key, routeKey(TravelProfile.Foot, listOf(b, a)))
    }
}
