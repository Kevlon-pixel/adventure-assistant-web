package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineArea
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMapTooLargeException
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.PlannedTripItem
import com.tripplanner.data.cover
import com.tripplanner.model.Place
import com.tripplanner.model.TripDestination
import com.tripplanner.res.Res
import com.tripplanner.res.offline_storage_failed
import com.tripplanner.res.offline_too_large
import com.tripplanner.ui.TripViewModel
import com.tripplanner.ui.base.uiText
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** Скачивание карты поездки по далёким городам с экрана поездки. */
class OfflineCitiesTest : ScreenModelTest() {
    private class FakeMaps(private val failure: Exception? = null) : OfflineMaps {
        val downloads = mutableListOf<List<OfflineArea>>()
        val refusal = MutableStateFlow(false)

        override fun refused(tripId: String): Flow<Boolean> = refusal

        override fun refusalShown(tripId: String) {
            refusal.value = false
        }

        override fun observe(tripId: String): Flow<OfflineMapState> = flowOf(OfflineMapState.NotSaved)

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) = error("not used")

        override suspend fun download(tripId: String, areas: List<OfflineArea>, style: MapStyle) {
            failure?.let { throw it }
            downloads += areas
        }

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    private val newYork = TripDestination(name = "Нью-Йорк", lat = 40.7128, lon = -74.006, radiusKm = 15.0, days = 1)
    private val tbilisi = TripDestination(name = "Тбилиси", lat = 41.6941, lon = 44.8337, radiusKm = 15.0, days = 1)

    private fun place(id: String, lat: Double, lon: Double) =
        Place(id, id, category = "museum", lat = lat, lon = lon, visitDurationMin = 60, popularity = 0.5)

    private val route = HttpStatusCode.OK to """{"profile":"foot","distance_m":1.0,"duration_s":1.0,
        "geometry":{"type":"LineString","coordinates":[[1,1],[2,2]]},"legs":[{"distance_m":1.0,"duration_s":1.0}],
        "approximate":false}"""

    private suspend fun Env.open(scope: CoroutineScope, maps: OfflineMaps, places: List<Place>, cities: List<TripDestination> = listOf(newYork, tbilisi)): TripViewModel {
        val id = trips.createTrip(
            "Два города", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 2), cities,
            places.map { PlannedTripItem(it, 0, null, null) },
        )
        return TripViewModel(id, trips, catalog, NoPhotos, maps, scope).tracked()
    }

    @Test
    fun bothCitiesAndRoutesAreSaved() = runTest(dispatcher) {
        val env = Env { call, _ -> route.takeIf { call == "POST /routes" } }
        val maps = FakeMaps()
        val model = env.open(
            backgroundScope, maps, listOf(place("moma", 40.7614, -73.9776), place("met", 40.7794, -73.9632)),
        )
        val state = model.await { it.items?.size == 2 && it.trip != null }

        model.downloadMap(MapStyle.Standard)

        // Маршрут дня для обоих способов передвижения строится вместе с картой.
        while (maps.downloads.isEmpty() || env.bodies("POST /routes").size < 2) delay(10)
        val areas = maps.downloads.single()
        assertEquals(2, areas.size)
        assertTrue(areas.cover(state.mapNeeds))
        assertTrue(areas.all { it.bounds.east - it.bounds.west < 1 })
    }

    @Test
    fun cityWithoutPlacesCanBeSaved() = runTest(dispatcher) {
        val maps = FakeMaps()
        val model = Env { _, _ -> null }.open(backgroundScope, maps, emptyList())
        model.await { it.items != null && it.trip != null }

        model.downloadMap(MapStyle.Standard)

        while (maps.downloads.isEmpty()) delay(10)
        assertEquals(2, maps.downloads.single().size)
    }

    @Test
    fun tooLargeMapIsExplained() = runTest(dispatcher) {
        for ((failure, text) in listOf(
            OfflineMapTooLargeException() to Res.string.offline_too_large,
            IllegalStateException("disk") to Res.string.offline_storage_failed,
        )) {
            val model = Env { _, _ -> null }.open(backgroundScope, FakeMaps(failure), emptyList())
            model.await { it.items != null && it.trip != null }
            model.downloadMap(MapStyle.Standard)
            assertEquals(uiText(text), model.await { it.message != null }.message)
        }
    }

    @Test
    fun planThatDoesNotFitIsRefusedBeforeDownloading() = runTest(dispatcher) {
        val maps = FakeMaps()
        val scattered = List(400) { place("p$it", lat = -60.0 + it / 20 * 6, lon = -170.0 + it % 20 * 17) }
        val model = Env { _, _ -> null }.open(backgroundScope, maps, scattered)
        model.await { it.items?.size == 400 && it.trip != null }

        model.downloadMap(MapStyle.Standard)

        assertEquals(uiText(Res.string.offline_too_large), model.await { it.message != null }.message)
        assertTrue(maps.downloads.isEmpty())
    }

    @Test
    fun refusalIsExplainedWhenTheScreenIsOpenedAgain() = runTest(dispatcher) {
        val maps = FakeMaps().apply { refusal.value = true }
        val model = Env { _, _ -> null }.open(backgroundScope, maps, emptyList())

        assertEquals(uiText(Res.string.offline_too_large), model.await { it.message != null }.message)
        assertEquals(false, maps.refusal.value)
    }

    @Test
    fun resumeAlsoSavesRoutes() = runTest(dispatcher) {
        val env = Env { call, _ -> route.takeIf { call == "POST /routes" } }
        val model = env.open(
            backgroundScope, FakeMaps(), listOf(place("moma", 40.7614, -73.9776), place("met", 40.7794, -73.9632)),
        )
        model.await { it.items?.size == 2 && it.trip != null }

        model.resumeMapDownload()

        // Пешком маршрут строит и сам экран, на машине — только сохранение вместе с картой.
        while (env.bodies("POST /routes").none { "car" in it }) delay(10)
    }
}
