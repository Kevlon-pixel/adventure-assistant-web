package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.PlannedTripItem
import com.tripplanner.model.AppJson
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.LineGeometry
import com.tripplanner.model.Place
import com.tripplanner.model.Route
import com.tripplanner.model.RouteLeg
import com.tripplanner.model.RouteRequest
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripStart
import com.tripplanner.ui.RouteState
import com.tripplanner.ui.TripViewModel
import com.tripplanner.ui.citiesByDay
import com.tripplanner.ui.dayCityArea
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** Экран поездки с городами: город и старт каждого дня, маршрут от старта и обратно. */
class TripStartRouteTest : ScreenModelTest() {
    private class SavedArea : OfflineMaps {
        var area: MapArea? = null

        override fun observe(tripId: String): Flow<OfflineMapState> = flowOf(OfflineMapState.NotSaved)

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) {
            this.area = area
        }

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    private val first = LocalDate(2027, 5, 1)
    private val hotel = TripStart("hotel", "Отель", 54.70, 20.50, "17")
    private val rome = TripDestination(1, "Рим", lat = 41.9, lon = 12.5, radiusKm = 10.0, days = 2, start = hotel)
    private val ostia = TripDestination(2, "Остия", lat = 41.7, lon = 12.3, radiusKm = 5.0, days = 1)

    private fun place(number: Int) = Place(
        id = "place-$number", name = "Место $number", category = "museum", lat = 54.70 + number / 1000.0, lon = 20.52,
        visitDurationMin = 90, popularity = 0.9,
    )

    private fun point(number: Int) = place(number).let { GeoPoint(it.lat, it.lon) }

    /** Маршрут, где каждый отрезок — 100 м и минута пути. */
    private fun router() = Env { call, body ->
        if (call != "POST /routes") return@Env null
        val request = AppJson.decodeFromString(RouteRequest.serializer(), body)
        if (request.points.size > 50) return@Env HttpStatusCode.UnprocessableEntity to """{"detail":"too many"}"""
        val legs = List(request.points.size - 1) { RouteLeg(100.0, 60.0) }
        HttpStatusCode.OK to AppJson.encodeToString(
            Route.serializer(),
            Route(
                request.profile, legs.size * 100.0, legs.size * 60.0,
                LineGeometry(coordinates = request.points.map { listOf(it.lon, it.lat) }), legs, false, "© OSM",
            ),
        )
    }

    private fun Env.requested() =
        bodies("POST /routes").map { AppJson.decodeFromString(RouteRequest.serializer(), it) }

    /** Поездка на [days] дней; [places] — сколько мест в каждом дне. */
    private suspend fun Env.open(
        scope: CoroutineScope, destinations: List<TripDestination>, days: Int, places: List<Int>,
        maps: OfflineMaps = SavedArea(),
    ): TripViewModel {
        val planned = places.flatMapIndexed { day, count -> List(count) { PlannedTripItem(place(it + 1), day, null, null) } }
        val id = trips.createTrip("Италия", null, first, first.plus(days - 1, DateTimeUnit.DAY), destinations, planned)
        return TripViewModel(id, trips, catalog, NoPhotos, maps, scope).tracked()
    }

    @Test
    fun extraDaysBelongToTheLastCityAndMissingOnesAreCut() {
        val cities = listOf(rome, ostia)

        assertEquals(listOf("Рим", "Рим", "Остия"), citiesByDay(cities, 3).map { it.name })
        assertEquals(listOf("Рим", "Рим", "Остия", "Остия", "Остия"), citiesByDay(cities, 5).map { it.name })
        assertEquals(listOf("Рим"), citiesByDay(cities, 1).map { it.name })
        assertTrue(citiesByDay(emptyList(), 3).isEmpty())
    }

    @Test
    fun shorteningTripDoesNotChangeStoredCities() = runTest(dispatcher) {
        val env = router()
        val model = env.open(backgroundScope, listOf(rome, ostia), days = 3, places = listOf(0, 0, 0))
        val id = model.await { it.dayCities.size == 3 }.trip!!.id

        env.trips.saveTrip(id, "Италия", null, first, first)

        assertEquals(listOf("Рим"), model.await { it.days.size == 1 }.dayCities.map { it.name })
        assertEquals(listOf(rome, ostia), env.store.trip(id)?.destinations)
    }

    @Test
    fun mapOfEmptyDayShowsItsCity() = runTest(dispatcher) {
        val model = router().open(backgroundScope, listOf(rome, ostia), days = 3, places = listOf(0, 0, 0))
        model.selectDay(2)

        val area = assertNotNull(model.await { it.dayCities.size == 3 }.dayCityArea)
        assertEquals(ostia.lat, (area.south + area.north) / 2, 1e-6)
        assertEquals(ostia.lon, (area.west + area.east) / 2, 1e-6)

        // Поездка без городов: показывать нечего, карта остаётся прежней.
        val plain = router().open(backgroundScope, emptyList(), days = 1, places = listOf(0))
        assertNull(plain.await { it.trip != null }.dayCityArea)
    }

    @Test
    fun dayRouteStartsAndEndsAtTheStartPoint() = runTest(dispatcher) {
        val env = router()
        val model = env.open(backgroundScope, listOf(rome, ostia), days = 3, places = listOf(2, 1, 2))

        model.await { it.route is RouteState.Ready }
        assertEquals(listOf(hotel.point, point(1), point(2), hotel.point), env.requested().single().points)

        // Одного места достаточно: дорога туда и обратно.
        model.selectDay(1)
        model.await { (it.route as? RouteState.Ready)?.route?.legs?.size == 2 }
        assertEquals(listOf(hotel.point, point(1), hotel.point), env.requested().last().points)

        // В городе без точки старта маршрут идёт только по местам.
        model.selectDay(2)
        model.await { (it.route as? RouteState.Ready)?.route?.legs?.size == 1 }
        assertEquals(listOf(point(1), point(2)), env.requested().last().points)
        assertNull(model.state.value.dayStart)
    }

    @Test
    fun emptyDayWithStartHasNoRoute() = runTest(dispatcher) {
        val env = router()
        val model = env.open(backgroundScope, listOf(rome), days = 1, places = listOf(0))

        val state = model.await { it.dayStart != null && it.items != null }

        assertTrue(state.routePoints(0).isEmpty())
        assertTrue(env.requested().isEmpty())
    }

    @Test
    fun longDayIsBuiltInPartsTheServerAccepts() = runTest(dispatcher) {
        val env = router()
        val model = env.open(backgroundScope, listOf(rome), days = 1, places = listOf(50))

        val ready = model.await { it.route is RouteState.Ready || it.route is RouteState.Failed }

        val route = assertIs<RouteState.Ready>(ready.route).route
        assertEquals(listOf(50, 3), env.requested().map { it.points.size })
        // Пятьдесят мест и дорога от старта и обратно.
        assertEquals(51, route.legs.size)
        assertEquals(5100.0, route.distanceM)
        assertEquals("© OSM", route.attribution)
        assertEquals(env.requested()[0].points.last(), env.requested()[1].points.first())
    }

    @Test
    fun fiftyPointsAreStillOneRequest() = runTest(dispatcher) {
        val env = router()
        env.catalog.route(TravelProfile.Foot, List(50, ::point))
        assertEquals(listOf(50), env.requested().map { it.points.size })
    }

    @Test
    fun savedMapCoversTheStartAndItsRoutesWorkOffline() = runTest(dispatcher) {
        val env = router()
        val maps = SavedArea()
        val model = env.open(backgroundScope, listOf(rome), days = 2, places = listOf(1, 2), maps)
        model.await { it.route is RouteState.Ready }

        model.downloadMap(MapStyle.Standard)

        while (env.requested().size < 4 || maps.area == null) delay(10)
        assertTrue(maps.area!!.contains(MapArea(west = 20.50, south = 54.70, east = 20.52, north = 54.702)))
        assertTrue(env.requested().all { it.points.first() == hotel.point && it.points.last() == hotel.point })
    }
}
