package com.tripplanner

import com.tripplanner.data.normalizeLongitude
import com.tripplanner.ui.shiftDay
import com.tripplanner.ui.splitDays
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WizardDaysTest {
    @Test
    fun extraDaysGoToFirstCities() {
        assertEquals(listOf(4, 3, 3), splitDays(10, 3))
        assertEquals(listOf(1, 1), splitDays(2, 2))
        assertEquals(emptyList(), splitDays(5, 0))
    }

    @Test
    fun shiftedDayComesFromNeighbour() {
        assertEquals(listOf(3, 1, 2), shiftDay(listOf(2, 2, 2), 0, more = true))
        // У следующего города взять нечего — день отдаёт тот, что дальше, а затем предыдущий.
        assertEquals(listOf(3, 1, 1), shiftDay(listOf(2, 1, 2), 0, more = true))
        assertEquals(listOf(1, 1, 3), shiftDay(listOf(2, 1, 2), 2, more = true))
        assertEquals(listOf(1, 3), shiftDay(listOf(2, 2), 0, more = false))
        assertEquals(listOf(3, 1), shiftDay(listOf(2, 2), 1, more = false))
    }

    @Test
    fun cityAlwaysKeepsOneDay() {
        assertNull(shiftDay(listOf(1, 3), 0, more = false))
        assertNull(shiftDay(listOf(3, 1, 1), 0, more = true))
        assertNull(shiftDay(listOf(5), 0, more = false))
    }

    @Test
    fun longitudeReturnsToTheUsualRange() {
        assertEquals(-170.0, normalizeLongitude(190.0))
        assertEquals(170.0, normalizeLongitude(-190.0))
        assertEquals(180.0, normalizeLongitude(180.0))
        assertEquals(20.5, normalizeLongitude(740.5))
    }
}
