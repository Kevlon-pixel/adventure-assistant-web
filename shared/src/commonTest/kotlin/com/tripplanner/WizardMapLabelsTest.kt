package com.tripplanner

import com.tripplanner.model.GeoPoint
import com.tripplanner.ui.platesBelow
import kotlin.test.Test
import kotlin.test.assertEquals

class WizardMapLabelsTest {

    private val moscow = GeoPoint(55.75, 37.62) to 110f
    private val khimki = GeoPoint(55.89, 37.43) to 100f
    private val tokyo = GeoPoint(35.68, 139.69) to 90f

    @Test
    fun lowerOfTwoOverlappingPlatesGoesBelowItsCity() {
        assertEquals(listOf(true, false, false), platesBelow(listOf(moscow, khimki, tokyo), zoom = 6.5))
    }

    @Test
    fun platesFarApartOnScreenStayAbove() {
        assertEquals(listOf(false, false, false), platesBelow(listOf(moscow, khimki, tokyo), zoom = 12.0))
    }

    @Test
    fun onlyOneOfTwoCitiesAtTheSamePointGoesBelow() {
        assertEquals(listOf(false, true), platesBelow(listOf(moscow, moscow), zoom = 6.5))
    }
}
