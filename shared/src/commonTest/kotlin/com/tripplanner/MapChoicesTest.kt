package com.tripplanner

import com.tripplanner.data.MapStyle
import com.tripplanner.map.ExternalMap
import com.tripplanner.map.mapStyleOf
import com.tripplanner.map.pointUrl
import com.tripplanner.map.searchUrl
import com.tripplanner.map.url
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import io.ktor.http.Url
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

    private fun place(
        name: String,
        lat: Double = 54.7065,
        lon: Double = 20.512,
        address: String? = null,
        city: String? = null,
    ) = Place(
        id = "1", name = name, category = "museum", lat = lat, lon = lon, address = address, city = city,
        visitDurationMin = 60, popularity = 0.5,
    )

    @Test
    fun reviewsAreSearchedByName() {
        val place = place("Музей янтаря", address = "площадь Маршала Василевского, 1", city = "Калининград")
        val name = "%D0%9C%D1%83%D0%B7%D0%B5%D0%B9%20%D1%8F%D0%BD%D1%82%D0%B0%D1%80%D1%8F"
        assertEquals(
            "https://yandex.ru/maps/?ll=20.512000,54.706500&z=17&text=$name",
            ExternalMap.Yandex.searchUrl(place),
        )
        assertEquals("https://2gis.ru/search/$name?m=20.512000,54.706500/17", ExternalMap.TwoGis.searchUrl(place))
        // В ссылке Google нет координат: место уточняет город.
        assertEquals(
            "Музей янтаря, Калининград",
            Url(ExternalMap.Google.searchUrl(place)!!).parameters["query"],
        )
    }

    @Test
    fun specialCharactersStayInTheName() {
        val name = "Кафе «Том & \"Джерри\"» #1 + 50% / бар?"
        val encoded = "%D0%9A%D0%B0%D1%84%D0%B5%20%C2%AB%D0%A2%D0%BE%D0%BC%20%26%20%22" +
            "%D0%94%D0%B6%D0%B5%D1%80%D1%80%D0%B8%22%C2%BB%20%231%20%2B%2050%25%20%2F%20%D0%B1%D0%B0%D1%80%3F"
        assertEquals(
            "https://www.google.com/maps/search/?api=1&query=$encoded",
            ExternalMap.Google.searchUrl(place(name)),
        )
        assertEquals(
            "https://yandex.ru/maps/?ll=20.512000,54.706500&z=17&text=$encoded",
            ExternalMap.Yandex.searchUrl(place(name)),
        )
        // Косая черта закодирована: иначе название разбилось бы на части пути.
        assertEquals(
            "https://2gis.ru/search/$encoded?m=20.512000,54.706500/17",
            ExternalMap.TwoGis.searchUrl(place(name)),
        )
    }

    @Test
    fun searchCoordinatesAreWrittenPlainly() {
        assertEquals(
            "https://yandex.ru/maps/?ll=-0.000010,-33.868800&z=17&text=Bar",
            ExternalMap.Yandex.searchUrl(place("Bar", lat = -33.8688, lon = -0.00001)),
        )
        assertEquals(
            "https://2gis.ru/search/Bar?m=-0.000010,-33.868800/17",
            ExternalMap.TwoGis.searchUrl(place("Bar", lat = -33.8688, lon = -0.00001)),
        )
    }

    @Test
    fun googleQueryHasOnlyWhatIsKnown() {
        fun query(place: Place) = Url(ExternalMap.Google.searchUrl(place)!!).parameters["query"]
        assertEquals("Bar, Paris", query(place("Bar", city = "Paris")))
        assertEquals("Bar, Main Street, 1", query(place("Bar", address = "Main Street, 1", city = " ")))
        assertEquals("Bar", query(place("Bar")))
    }

    @Test
    fun placeWithoutNameHasNoReviewLinks() {
        for (map in ExternalMap.entries) assertNull(map.searchUrl(place("  ")))
    }
}
