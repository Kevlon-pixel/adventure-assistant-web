package com.tripplanner

import com.tripplanner.model.Destination
import com.tripplanner.model.Place
import com.tripplanner.ui.alignedLines
import com.tripplanner.ui.cityName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaceCardTest {
    private val paris = Destination(name = "Париж", lat = 48.8566, lon = 2.3522, radiusKm = 15.0)
    private val versailles = Destination(name = "Версаль", lat = 48.8049, lon = 2.1204, radiusKm = 15.0)

    private fun place(lat: Double, lon: Double) = Place(
        "1", "Место", category = "sight", lat = lat, lon = lon, city = "Нёйи-сюр-Сен", visitDurationMin = 60, popularity = 0.5,
    )

    @Test
    fun cityComesFromTheTripAndNotFromTheDistrict() {
        val tower = place(48.8584, 2.2945)
        assertEquals("Париж", tower.cityName(listOf(versailles, paris)))
        assertNull(tower.cityName(emptyList()))
        assertNull(tower.cityName(listOf(paris.copy(lat = 35.0))))
    }

    @Test
    fun cityNearTheDateLineIsFound() {
        val suva = Destination(name = "Сува", lat = -18.0, lon = 179.99, radiusKm = 20.0)
        assertEquals("Сува", place(-18.0, -179.95).cityName(listOf(suva)))
    }

    @Test
    fun namesAreAlignedOnlyWhenTheyDifferByOneLine() {
        assertEquals(2, alignedLines(listOf(1, 2)))
        assertEquals(0, alignedLines(listOf(1, 3)))
        assertEquals(0, alignedLines(listOf(2, 2)))
        assertEquals(0, alignedLines(listOf(1)))
    }
}
