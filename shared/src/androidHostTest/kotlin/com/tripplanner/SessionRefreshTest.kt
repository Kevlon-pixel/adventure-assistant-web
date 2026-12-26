package com.tripplanner

import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.ApiException
import com.tripplanner.data.NetworkException
import com.tripplanner.data.SessionStore
import com.tripplanner.data.createHttpClient
import com.tripplanner.data.isTemporary
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Pace
import com.tripplanner.model.RouteRequest
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.TokenPair
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.TripPlanRequest
import com.tripplanner.model.User
import com.tripplanner.res.Res
import com.tripplanner.res.error_session_expired
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Вход завершается, только когда сервер прямо сказал, что токен обновления не действует. */
class SessionRefreshTest {
    /**
     * Сервер, для которого токен «access» уже истёк. [refresh] — код и тело ответа на обновление,
     * null — нет сети; [refused] — чем он отвечает на плохой токен там, где вход необязателен.
     */
    private class Env(
        private val refused: HttpStatusCode = HttpStatusCode.Unauthorized,
        private val onRefresh: (SessionStore) -> Unit = {},
        private val refresh: Pair<Int, String>?,
    ) {
        /** Путь и токен каждого запроса. */
        val requests = mutableListOf<Pair<String, String?>>()
        val session = SessionStore(MapSettings()).apply {
            serverUrl = "http://test"
            saveTokens(TokenPair("access", "refresh"))
            saveUser(User("user-1", "a@example.com", "Анна", "user"))
            dataOwnerId = "user-1"
        }
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine { request ->
            val path = request.url.encodedPath.removePrefix("/api/v1")
            val token = request.headers[HttpHeaders.Authorization]
            requests += path to token
            val good = token == "Bearer fresh"
            when {
                path == "/auth/refresh" -> {
                    onRefresh(session)
                    val (status, body) = refresh ?: throw IOException("offline")
                    respond(body, HttpStatusCode.fromValue(status), json)
                }
                path in OPTIONAL && (good || token == null) -> respond(OPTIONAL.getValue(path), HttpStatusCode.OK, json)
                path in OPTIONAL -> respond("""{"detail":"refused"}""", refused, json)
                good -> respond("""{"cursor":1}""", HttpStatusCode.OK, json)
                else -> respond("""{"detail":"Invalid or expired token"}""", HttpStatusCode.Unauthorized, json)
            }
        }
        val api = Api(session, createHttpClient(engine))

        suspend fun route() = api.route(RouteRequest(TravelProfile.Foot, listOf(GeoPoint(54.7, 20.5), GeoPoint(54.8, 20.6))))
    }

    private val sync = SyncRequest(0, emptyList(), emptyList(), emptyList())
    private val renewed = 200 to """{"access_token":"fresh","refresh_token":"refresh-2"}"""
    private val ended = 401 to """{"detail":"Invalid or expired refresh token"}"""

    @Test
    fun temporaryRefreshFailureKeepsTheSession() = runTest {
        val failures = listOf(
            null,
            429 to """{"detail":"Too many attempts, try again in a minute"}""",
            500 to "{}",
            503 to "<html>",
            403 to "<html>",
            200 to "<html>captive portal</html>",
            200 to "{}",
        )
        for (failure in failures) {
            val env = Env(refresh = failure)

            assertTrue(assertFailsWith<Exception> { env.api.sync(sync) }.isTemporary(), "$failure")
            assertTrue(assertFailsWith<Exception> { env.route() }.isTemporary(), "$failure")

            assertEquals("user-1", env.session.user.value?.id, "$failure")
            assertEquals("refresh", env.session.refreshToken, "$failure")
            assertFalse(env.session.expired.value, "$failure")
        }
    }

    @Test
    fun invalidRefreshTokenEndsTheSessionAndTellsTheUser() = runTest {
        val env = Env(refresh = ended)

        val error = assertFailsWith<ApiException> { env.api.sync(sync) }

        assertEquals(uiText(Res.string.error_session_expired), error.toUiText())
        assertNull(env.session.user.value)
        assertNull(env.session.accessToken)
        // Чьи поездки на устройстве, помним: вход в тот же аккаунт их сохранит.
        assertEquals("user-1", env.session.dataOwnerId)
        assertTrue(env.session.expired.value)
        env.session.expiredShown()
        assertFalse(env.session.expired.value)
    }

    @Test
    fun optionalRequestIsRepeatedAsGuestAfterSessionEnds() = runTest {
        val env = Env(refresh = ended)

        env.route()

        assertEquals(listOf("/routes" to "Bearer access", "/auth/refresh" to null, "/routes" to null), env.requests)
        assertNull(env.session.user.value)
    }

    @Test
    fun guestGetsTripPlanAfterSessionEnds() = runTest {
        val env = Env(refresh = ended)

        env.api.tripPlan(TripPlanRequest(emptyList(), emptyList(), TravelProfile.Foot, Pace.Normal))

        val path = "/recommendations/trip-plan"
        assertEquals(listOf(path to "Bearer access", "/auth/refresh" to null, path to null), env.requests)
    }

    @Test
    fun requestLimitDoesNotRenewTheToken() = runTest {
        val env = Env(refused = HttpStatusCode.TooManyRequests, refresh = renewed)

        assertEquals(429, assertFailsWith<ApiException> { env.route() }.status)

        assertEquals(listOf<Pair<String, String?>>("/routes" to "Bearer access"), env.requests)
        assertEquals("access", env.session.accessToken)
    }

    @Test
    fun answerThatCameAfterLogoutDoesNotRestoreTheSession() = runTest {
        for (answer in listOf(renewed, ended)) {
            val env = Env(refresh = answer, onRefresh = { it.clear() })

            assertFailsWith<ApiException> { env.api.sync(sync) }

            assertNull(env.session.accessToken)
            assertFalse(env.session.expired.value)
        }
    }

    @Test
    fun brokenAnswerIsReportedAsNoConnection() = runTest {
        assertIs<NetworkException>(assertFailsWith<Exception> { Env(refresh = 200 to "<html>").api.sync(sync) })
    }

    private companion object {
        const val ROUTE = """{"profile":"foot","distance_m":10,"duration_s":10,"approximate":false,"legs":[],
            "geometry":{"type":"LineString","coordinates":[[20.5,54.7],[20.6,54.8]]}}"""

        /** Запросы, для которых вход необязателен, и ответы на них. */
        val OPTIONAL = mapOf("/routes" to ROUTE, "/recommendations/trip-plan" to """{"days":[],"uncovered_interests":[]}""")
    }
}
