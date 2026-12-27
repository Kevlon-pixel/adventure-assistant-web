package com.tripplanner

import androidx.compose.ui.unit.dp
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.TripItem
import com.tripplanner.ui.WEEKDAYS_SHORT
import com.tripplanner.ui.byTime
import com.tripplanner.ui.changeVisit
import com.tripplanner.ui.monthWeeks
import com.tripplanner.ui.monthYear
import com.tripplanner.ui.stayHeight
import com.tripplanner.ui.tripDays
import com.tripplanner.ui.tripMonths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Сетка месяца, длина цветной линии, порядок событий дня и шаги выбора времени посещения. */
class TripCalendarTest {
    @Test
    fun coloredLineGrowsWithVisit() {
        assertEquals(32.dp, stayHeight(null))
        assertEquals(50f, stayHeight(60).value, 0.01f)
        assertEquals(68f, stayHeight(120).value, 0.01f)
        assertEquals(122f, stayHeight(300).value, 0.01f)
    }

    @Test
    fun weekStartsOnMonday() {
        assertEquals(listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс"), WEEKDAYS_SHORT)
        // 1 мая 2027 года — суббота: перед ним пять пустых клеток.
        val weeks = monthWeeks(LocalDate(2027, 5, 1))
        assertEquals(List(5) { null } + LocalDate(2027, 5, 1) + LocalDate(2027, 5, 2), weeks.first())
        assertEquals(LocalDate(2027, 5, 3), weeks[1].first())
        // Месяц заканчивается понедельником 31 мая, остаток недели пуст.
        assertEquals(listOf(LocalDate(2027, 5, 31)) + List(6) { null }, weeks.last())
        assertTrue(weeks.all { it.size == 7 })
        assertEquals(31, weeks.flatten().count { it != null })
    }

    @Test
    fun shortFebruaryFitsFourWeeks() {
        // Февраль 2027 года начинается с понедельника и пустых клеток не оставляет.
        val weeks = monthWeeks(LocalDate(2027, 2, 14))
        assertEquals(4, weeks.size)
        assertTrue(weeks.flatten().none { it == null })
    }

    @Test
    fun tripOverSeveralMonthsHasAPageForEach() {
        val months = tripMonths(tripDays(LocalDate(2026, 12, 30), LocalDate(2027, 2, 1)))
        assertEquals(listOf("Декабрь 2026", "Январь 2027", "Февраль 2027"), months.map { it.monthYear() })
    }

    @Test
    fun eventsGoByTimeAndUntimedStayLastInPlanOrder() {
        fun item(id: String, position: Int, time: LocalTime?) = PlannedItem(
            TripItem(id, "trip", dayIndex = 0, position = position, startTime = time, updatedAt = ""),
            place = null,
        )
        val items = listOf(
            item("a", 0, null),
            item("b", 1, LocalTime(15, 0)),
            item("c", 2, LocalTime(9, 30)),
            item("d", 3, null),
        )
        assertEquals(listOf("c", "b", "a", "d"), byTime(items).map { it.item.id })
    }

    @Test
    fun visitTimeStaysBetweenFiveMinutesAndTwelveHours() {
        assertEquals(10, changeVisit(5, 5))
        assertNull(changeVisit(5, -5))
        assertNull(changeVisit(60, -60))
        assertEquals(12 * 60, changeVisit(11 * 60, 60))
        assertNull(changeVisit(12 * 60, 5))
        // Время не на делении шкалы встаёт на соседнее деление.
        assertEquals(50, changeVisit(47, 5))
        assertEquals(45, changeVisit(47, -5))
        assertEquals(120, changeVisit(115, 5))
    }
}
