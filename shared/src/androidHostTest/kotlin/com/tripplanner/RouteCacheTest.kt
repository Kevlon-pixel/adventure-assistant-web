package com.tripplanner

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.LocalStore
import com.tripplanner.data.NetworkException
import com.tripplanner.data.SessionStore
import com.tripplanner.data.createHttpClient
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.TravelProfile
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** Маршруты на устройстве: срок хранения, работа без сети, подпись источника. */
class RouteCacheTest {
    private var time = Instant.parse("2027-05-01T10:00:00Z")
    private var online = true
    private var attribution = """"© OpenStreetMap contributors, FOSSGIS""""
    private var requests = 0
    private var approximate = { _: Int -> false }

    private val catalog = CatalogRepository(
        LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) }),
        Api(
            SessionStore(MapSettings()).apply { serverUrl = "http://test" },
            createHttpClient(
                MockEngine {
                    if (!online) throw IOException("offline")
                    requests++
                    respond(
                        """{"profile":"foot","distance_m":$requests,"duration_s":900.0,"geometry":{"type":"LineString",
                        "coordinates":[[20.52,54.72],[20.53,54.73]]},"legs":[{"distance_m":1200.0,"duration_s":900.0}],
                        "approximate":${approximate(requests)},"attribution":$attribution}""",
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                },
            ),
        ),
        object : Clock {
            override fun now(): Instant = time
        },
    )

    private suspend fun route() =
        catalog.route(TravelProfile.Foot, listOf(GeoPoint(54.72, 20.52), GeoPoint(54.73, 20.53)))

    @Test
    fun routeIsRebuiltAfterThirtyDays() = runTest {
        assertEquals(1.0, route().distanceM)
        time += 30.days
        assertEquals(1.0, route().distanceM)
        time += 1.seconds
        assertEquals(2.0, route().distanceM)
        // Срок отсчитывается от нового ответа.
        time += 29.days
        assertEquals(2.0, route().distanceM)
    }

    @Test
    fun expiredRouteIsUsedOnlyOffline() = runTest {
        route()
        time += 100.days
        online = false
        assertEquals(1.0, route().distanceM)
        online = true
        assertEquals(2.0, route().distanceM)
    }

    @Test
    fun unknownRouteOfflineFails() = runTest {
        online = false
        assertFailsWith<NetworkException> { route() }
    }

    @Test
    fun routeSavedInTheFutureIsNotTrusted() = runTest {
        route()
        time -= 1.days
        assertEquals(2.0, route().distanceM)
    }

    @Test
    fun oneApproximatePartMakesTheWholeRouteApproximate() = runTest {
        val points = List(120) { GeoPoint(54.70 + it / 1000.0, 20.52) }
        for (bad in 1..3) {
            requests = 0
            approximate = { it == bad }
            // Другие точки на каждом шаге: точные части запоминаются.
            val route = catalog.route(TravelProfile.Foot, points.map { it.copy(lon = it.lon + bad) })
            assertEquals(3, requests)
            assertTrue(route.approximate, "часть $bad")
        }
        requests = 0
        approximate = { false }
        assertFalse(catalog.route(TravelProfile.Car, points).approximate)
    }

    @Test
    fun attributionIsStoredWithTheRoute() = runTest {
        route()
        online = false
        assertEquals("© OpenStreetMap contributors, FOSSGIS", route().attribution)
    }

    @Test
    fun missingAttributionStaysMissing() = runTest {
        attribution = "null"
        assertNull(route().attribution)
    }
}
