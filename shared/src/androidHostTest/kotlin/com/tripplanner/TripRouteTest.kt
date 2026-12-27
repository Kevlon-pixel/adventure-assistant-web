package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.model.Place
import com.tripplanner.model.TravelProfile
import com.tripplanner.res.Res
import com.tripplanner.res.way_car
import com.tripplanner.res.way_foot
import com.tripplanner.ui.RouteState
import com.tripplanner.ui.TripViewModel
import com.tripplanner.ui.legsBetween
import com.tripplanner.ui.shown
import com.tripplanner.ui.way
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** Маршрут дня: повтор после сбоя, приближённый маршрут и способ передвижения. */
class TripRouteTest : ScreenModelTest() {
    private object NoOfflineMaps : OfflineMaps {
        override fun observe(tripId: String): Flow<OfflineMapState> = flowOf(OfflineMapState.NotSaved)

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) = Unit

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    private val museum = Place(
        id = "place-1", name = "Музей янтаря", category = "museum", lat = 54.7220, lon = 20.5226,
        visitDurationMin = 90, popularity = 0.9,
    )

    private fun route(approximate: Boolean, profile: String = "foot", distanceM: Double = 1200.0) = HttpStatusCode.OK to
        """{"profile":"$profile","distance_m":$distanceM,
        "duration_s":900.0,"geometry":{"type":"LineString","coordinates":[[20.52,54.72],[20.53,54.73]]},
        "legs":[{"distance_m":1200.0,"duration_s":900.0}],"approximate":$approximate}"""

    /** Поездка на день с двумя местами. */
    private suspend fun Env.openTrip(scope: CoroutineScope): TripViewModel {
        val day = LocalDate(2027, 5, 1)
        val tripId = trips.saveTrip(null, "Калининград", null, day, day)
        trips.addPlace(tripId, museum, dayIndex = 0)
        trips.addPlace(tripId, museum.copy(id = "place-2", lat = 54.7141, lon = 20.5336), dayIndex = 0)
        return TripViewModel(tripId, trips, catalog, NoPhotos, NoOfflineMaps, scope).tracked()
    }

    @Test
    fun routeFailedOfflineIsBuiltOnRetry() = runTest(dispatcher) {
        var online = false
        val env = Env { _, _ -> if (online) route(approximate = false) else null }
        val model = env.openTrip(backgroundScope)
        model.await { it.route is RouteState.Failed }

        online = true
        model.retryRoute()

        val ready = model.await { it.route is RouteState.Ready }
        assertEquals(1200.0, assertIs<RouteState.Ready>(ready.route).route.distanceM)
        assertEquals(900.0, legsBetween(ready.dayItems!!, ready.route)?.single()?.durationS)
    }

    @Test
    fun approximateRouteHasNoExactTimeBetweenItems() = runTest(dispatcher) {
        val env = Env { _, _ -> route(approximate = true) }
        val model = env.openTrip(backgroundScope)

        val ready = model.await { it.route is RouteState.Ready }

        assertNull(legsBetween(ready.dayItems!!, ready.route))
    }

    /** Показывается ли маршрут, который ответил сервер. */
    private suspend fun Env.shows(scope: CoroutineScope): Boolean {
        val route = openTrip(scope).await { it.route is RouteState.Ready }.route
        return route.shown != null
    }

    @Test
    fun straightLinesAcrossTheWorldAreNotShownAsRoute() = runTest(dispatcher) {
        // Столько сервер ответил пользователю: 25 257 км пешком.
        assertFalse(Env { _, _ -> route(approximate = true, distanceM = 25_257_000.0) }.shows(backgroundScope))
        assertFalse(Env { _, _ -> route(approximate = true, distanceM = 50_001.0) }.shows(backgroundScope))
        assertFalse(Env { _, _ -> route(approximate = true, profile = "car", distanceM = 1_000_001.0) }.shows(backgroundScope))
    }

    @Test
    fun usualRoutesStayVisible() = runTest(dispatcher) {
        // Недалёкий приближённый маршрут показывается с пометкой, на машине предел свой.
        assertTrue(Env { _, _ -> route(approximate = true, distanceM = 50_000.0) }.shows(backgroundScope))
        assertTrue(Env { _, _ -> route(approximate = true, profile = "car", distanceM = 50_001.0) }.shows(backgroundScope))
        // Построенному по дорогам верим, какой бы длины он ни был.
        assertTrue(Env { _, _ -> route(approximate = false, distanceM = 60_000.0) }.shows(backgroundScope))
    }

    @Test
    fun routeNamesTheWayOfTravel() {
        assertEquals(Res.string.way_foot, TravelProfile.Foot.way)
        assertEquals(Res.string.way_car, TravelProfile.Car.way)
    }
}
