package com.tripplanner

import androidx.compose.ui.unit.dp
import com.tripplanner.ui.kit.citySlot
import com.tripplanner.ui.kit.fitsStations
import com.tripplanner.ui.kit.markRanges
import com.tripplanner.ui.kit.monthsBetween
import com.tripplanner.ui.kit.pickRange
import com.tripplanner.ui.kit.splitByCity
import com.tripplanner.ui.kit.stepInCircle
import com.tripplanner.ui.kit.tripSlots
import com.tripplanner.ui.kit.withHardSpaces
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/** Правила общих компонентов: цвета городов, выбор дат, раскладка станций, переносы. */
class RouteKitTest {
    @Test
    fun cityColorComesFromItsName() {
        val expected = mapOf(
            "Токио" to 0, "Киото" to 2, "Калининград" to 6, "Париж" to 4, "Осака" to 1,
            "Казань" to 0, "Светлогорск" to 7, "Санкт-Петербург" to 3, "Орёл" to 0,
            "Бангкок" to 5, "Берлин" to 5, "Гонолулу" to 5, "Нью-Йорк" to 4, "Мюнхен" to 4,
            "Лос-Анджелес" to 6, "Прага" to 6, "Стамбул" to 3,
        )
        assertEquals(expected, expected.mapValues { citySlot(it.key) })
        assertEquals(citySlot("Орёл"), citySlot(" орел "))
    }

    @Test
    fun citiesOfOneTripGetMatchingColors() {
        assertEquals(listOf(0, 2), tripSlots(listOf("Токио", "Киото")))
        assertEquals(listOf(6, 3), tripSlots(listOf("Калининград", "Светлогорск")))
        assertEquals(listOf(0, 2, 4), tripSlots(listOf("Токио", "Киото", "Осака")))
        assertEquals(listOf(5, 3), tripSlots(listOf("Бангкок", "Пхукет")))
        assertEquals(listOf(5, 3, 6, 1, 4), tripSlots(listOf("Берлин", "Дрезден", "Прага", "Вена", "Будапешт")))
        assertEquals(emptyList(), tripSlots(emptyList()))
    }

    @Test
    fun neighboursNeverShareColor() {
        val names = listOf("Токио", "Казань", "Орёл", "Калининград", "Зеленоградск", "Париж", "Киото", "Осака")
        val slots = tripSlots(List(20) { names[it % names.size] })
        slots.zipWithNext().forEach { (a, b) -> assertNotEquals(a, b) }
    }

    @Test
    fun daysSplitByCity() {
        assertEquals(
            listOf("Токио" to 0..1, "Киото" to 2..2, "Токио" to 3..3),
            splitByCity(4, listOf("Токио", "Токио", "Киото", "Токио")),
        )
        assertEquals(listOf(null to 0..2), splitByCity(3, emptyList()))
        assertEquals(emptyList(), splitByCity(0, emptyList()))
    }

    @Test
    fun rangeStartsAgainAfterBothDays() {
        val (a, b, c) = listOf(3, 5, 8).map { LocalDate(2027, 1, it) }
        assertEquals(b to null, pickRange(null, null, b))
        assertEquals(b to c, pickRange(b, null, c))
        // Второе нажатие на тот же день — поездка на один день.
        assertEquals(b to b, pickRange(b, null, b))
        assertEquals(a to null, pickRange(b, null, a))
        assertEquals(c to null, pickRange(a, b, c))
    }

    @Test
    fun monthsAreCountedAcrossYears() {
        assertEquals(0, monthsBetween(LocalDate(2026, 12, 31), LocalDate(2026, 12, 1)))
        assertEquals(2, monthsBetween(LocalDate(2026, 12, 31), LocalDate(2027, 2, 1)))
    }

    @Test
    fun stationsFitOrFold() {
        // Ширина телефона за вычетом полей экрана и карточки.
        fun room(phone: Int) = (phone - 32 - 36).dp
        assertTrue(fitsStations(room(390), 6))
        assertTrue(fitsStations(room(360), 6))
        assertFalse(fitsStations(room(340), 6))
        assertTrue(fitsStations(room(320), 5))
        assertFalse(fitsStations(1000.dp, 7))
    }

    @Test
    fun timeStepsGoRoundTheClock() {
        assertEquals(0, stepInCircle(23, 1, 24))
        assertEquals(23, stepInCircle(0, -1, 24))
        assertEquals(50, stepInCircle(47, 5, 60))
        assertEquals(45, stepInCircle(47, -5, 60))
        assertEquals(0, stepInCircle(55, 5, 60))
        assertEquals(55, stepInCircle(0, -5, 60))
    }

    @Test
    fun numbersStayWithUnitsAndShortWordsWithNext() {
        assertEquals("1\u00A0ч\u00A030\u00A0мин", "1 ч 30 мин".withHardSpaces())
        assertEquals("Токио и\u00A0Киото", "Токио и Киото".withHardSpaces())
        assertEquals("10–17\u00A0января, 7\u00A0мест", "10–17 января, 7 мест".withHardSpaces())
        assertEquals("Дом на\u00A0горе", "Дом на горе".withHardSpaces())
    }

    @Test
    fun searchMatchesAreFoundInAnyCaseAndAcrossHardSpaces() {
        assertEquals(listOf(0..3, 15..18), markRanges("Токийская баня токи", "ТОКИ"))
        assertEquals(listOf(0..5), markRanges("По\u00A0мосту", "по мос"))
        assertEquals(listOf(6..11), markRanges("Санкт-\u200BПетербург", "петерб").map { it.first - 1..it.last - 1 })
        assertEquals(listOf(4..9), markRanges("Санкт-\u200BПетербург", "т-пет"))
        assertEquals(listOf(4..4), markRanges("C++ (1)", "("))
        assertEquals(emptyList(), markRanges("Токио", " "))
        assertEquals(emptyList(), markRanges("Токио", null))
    }
}
