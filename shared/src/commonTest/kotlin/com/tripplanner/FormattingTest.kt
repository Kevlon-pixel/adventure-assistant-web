package com.tripplanner

import com.tripplanner.data.routeKey
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.TravelProfile
import com.tripplanner.ui.citiesCount
import com.tripplanner.ui.daysCount
import com.tripplanner.ui.formatDateRange
import com.tripplanner.ui.formatDayRange
import com.tripplanner.ui.formatDistance
import com.tripplanner.ui.formatDuration
import com.tripplanner.ui.formatMoment
import com.tripplanner.ui.formatOpeningHours
import com.tripplanner.ui.formatTime
import com.tripplanner.ui.phoneUri
import com.tripplanner.ui.pickerMillisToDate
import com.tripplanner.ui.placesCount
import com.tripplanner.ui.residentsCount
import com.tripplanner.ui.splitPhones
import com.tripplanner.ui.toPickerMillis
import com.tripplanner.ui.tripDays
import com.tripplanner.ui.weekdayDayMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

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
    fun dayRangeOmitsYear() {
        assertEquals("1 мая", formatDayRange(LocalDate(2027, 5, 1), LocalDate(2027, 5, 1)))
        assertEquals("1–3 мая", formatDayRange(LocalDate(2027, 5, 1), LocalDate(2027, 5, 3)))
        assertEquals("31 декабря – 2 января", formatDayRange(LocalDate(2027, 12, 31), LocalDate(2028, 1, 2)))
    }

    @Test
    fun countsAgreeWithTheirNouns() {
        assertEquals(listOf("1 день", "3 дня", "11 дней"), listOf(1, 3, 11).map(::daysCount))
        assertEquals(listOf("21 город", "2 города", "5 городов"), listOf(21, 2, 5).map(::citiesCount))
        assertEquals(
            listOf("0 жителей", "801 житель", "1 331 482 жителя"),
            listOf(0, 801, 1_331_482).map(::residentsCount),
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

    @Test
    fun openingHoursAreReadableInRussian() {
        assertEquals(listOf("Вт–вс 10:00–18:00"), formatOpeningHours("Tu-Su 10:00-18:00"))
        assertEquals(listOf("Круглосуточно"), formatOpeningHours("24/7"))
        // Правило без дней недели действует каждый день.
        assertEquals(listOf("Ежедневно 10:00–21:00"), formatOpeningHours("10:00-21:00"))
        assertEquals(listOf("Ежедневно 08:00–20:00"), formatOpeningHours("Mo-Su 08:00-20:00"))
        // Каждое правило — своей строкой; выходные, перечисления и праздники переведены.
        assertEquals(
            listOf("Пн выходной", "Вт, ср, пт–вс 10:00–19:00", "Чт 10:00–21:00"),
            formatOpeningHours("Mo off; Tu,We,Fr-Su 10:00-19:00; Th 10:00-21:00"),
        )
        assertEquals(
            listOf("Пн–пт 11:00–21:00", "Праздники 10:00–21:00"),
            formatOpeningHours("Mo-Fr 11:00-21:00; PH 10:00-21:00"),
        )
        // Сезонные часы и работа без перерыва.
        assertEquals(
            listOf("Сен–май: ежедневно 10:00–17:00", "Июн–авг: ежедневно 10:00–18:00"),
            formatOpeningHours("Sep-May: Mo-Su 10:00-17:00; Jun-Aug: Mo-Su 10:00-18:00"),
        )
        assertEquals(listOf("Вс–пн круглосуточно"), formatOpeningHours("Su-Mo 00:00-24:00"))
        // Незнакомое слово остаётся как есть, а не пропадает.
        assertEquals(listOf("Пн–пт 10:00–18:00 appointment"), formatOpeningHours("Mo-Fr 10:00-18:00 appointment"))
    }

    @Test
    fun phonesAreSplitAndDialable() {
        assertEquals(
            listOf("+7 4012 467143", "+7 4012 467131"),
            splitPhones("+7 4012 467143; +7 4012 467131"),
        )
        assertEquals("tel:+74012531744", phoneUri("+7 4012 53-17-44"))
    }

    @Test
    fun momentIsShownByDeviceClock() {
        val kaliningrad = TimeZone.of("Europe/Kaliningrad")
        // Заметку записали в 14:20 по Гринвичу — в Калининграде это 16:20.
        assertEquals("29 ноября, 16:20", formatMoment("2026-11-29T14:20:31Z", kaliningrad))
        // Около полуночи дата берётся местная, а не по Гринвичу.
        assertEquals("1 декабря, 00:05", formatMoment("2026-11-30T22:05:00Z", kaliningrad))
        // Запись, которую не разобрать, даты не даёт — на экране её просто нет.
        assertEquals(null, formatMoment("вчера", kaliningrad))
    }
}
