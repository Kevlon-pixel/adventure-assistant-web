package com.tripplanner

import com.tripplanner.data.MapStyle
import com.tripplanner.map.ExternalMap
import com.tripplanner.map.mapStyleOf
import com.tripplanner.map.pointUrl
import com.tripplanner.map.url
import com.tripplanner.model.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MapChoicesTest {
    private val cathedral = GeoPoint(lat = 54.7065, lon = 20.512)

    @Test
    fun everyStyleHasItsOwnAddress() {
        assertEquals("https://tiles.openfreemap.org/styles/liberty", MapStyle.Standard.url)
        assertEquals(MapStyle.entries.size, MapStyle.entries.map { it.url }.toSet().size)
        // По адресу в описании сохранённого участка вид находится обратно.
        for (style in MapStyle.entries) assertEquals(style, mapStyleOf(style.url))
        assertNull(mapStyleOf("https://example.com/styles/other"))
    }

    @Test
    fun externalMapsGetThePoint() {
        // У Яндекса и 2ГИС первой идёт долгота, у Google — широта.
        assertEquals(
            "https://yandex.ru/maps/?pt=20.512000,54.706500&z=17&l=map",
            ExternalMap.Yandex.pointUrl(cathedral),
        )
        assertEquals(
            "https://2gis.ru/geo/20.512000,54.706500?m=20.512000,54.706500/17",
            ExternalMap.TwoGis.pointUrl(cathedral),
        )
        assertEquals(
            "https://www.google.com/maps/search/?api=1&query=54.706500,20.512000",
            ExternalMap.Google.pointUrl(cathedral),
        )
    }

    @Test
    fun coordinatesAreWrittenPlainly() {
        // Малые и отрицательные значения — без «1.0E-5» и без «-0».
        val url = ExternalMap.Google.pointUrl(GeoPoint(lat = -0.00001, lon = 0.0000001))
        assertEquals("https://www.google.com/maps/search/?api=1&query=-0.000010,0.000000", url)
        assertEquals(
            "https://www.google.com/maps/search/?api=1&query=-33.868800,151.209300",
            ExternalMap.Google.pointUrl(GeoPoint(lat = -33.8688, lon = 151.2093)),
        )
    }
}
