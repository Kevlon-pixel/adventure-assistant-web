package com.tripplanner

import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.ApiException
import com.tripplanner.data.SessionStore
import com.tripplanner.data.createHttpClient
import com.tripplanner.data.createImageHttpClient
import com.tripplanner.model.TokenPair
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Загрузка картинок: изображения своего сервера запрашиваются с токеном, чужие — без. */
class ImageClientTest {
    /** [validToken] — токен доступа, который сервер сейчас принимает. */
    private class Env(validToken: String = "access", private val refreshStatus: HttpStatusCode = HttpStatusCode.OK) {
        val requests = mutableListOf<Pair<String, String?>>()
        var accepted = validToken
        val session = SessionStore(MapSettings()).apply {
            serverUrl = "http://server"
            saveTokens(TokenPair("access", "refresh"))
        }
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine { request ->
            val auth = request.headers[HttpHeaders.Authorization]
            requests += request.url.toString() to auth
            when {
                request.url.encodedPath.endsWith("/auth/refresh") -> if (refreshStatus == HttpStatusCode.OK) {
                    accepted = "fresh"
                    respond("""{"access_token":"fresh","refresh_token":"refresh-2"}""", HttpStatusCode.OK, json)
                } else {
                    respond("""{"detail":"expired"}""", refreshStatus, json)
                }
                request.url.host != "server" -> respond("public image")
                auth == "Bearer $accepted" -> respond("private image")
                // Фотография каталога видна и гостю, но плохой токен — отказ и для неё.
                auth == null && request.url.encodedPath.startsWith("/media/catalog/") -> respond("catalog image")
                else -> respond("", HttpStatusCode.Unauthorized)
            }
        }
        val images = createImageHttpClient(session, Api(session, createHttpClient(engine)), engine)
    }

    @Test
    fun ownServerImagesAreRequestedWithToken() = runTest {
        val env = Env()

        assertEquals("private image", env.images.get("http://server/media/u/1.jpg").bodyAsText())

        assertEquals(listOf<Pair<String, String?>>("http://server/media/u/1.jpg" to "Bearer access"), env.requests)
    }

    @Test
    fun foreignServersNeverSeeTheToken() = runTest {
        val env = Env()

        env.images.get("https://commons.wikimedia.org/wiki/Special:FilePath/X.jpg")
        // Адрес, который только начинается так же, как адрес сервера, — тоже чужой.
        env.images.get("http://server.evil.example/media/u/1.jpg")

        assertEquals(listOf(null, null), env.requests.map { it.second })
    }

    @Test
    fun expiredTokenIsRefreshedOnceAndRequestRepeated() = runTest {
        val env = Env(validToken = "fresh")

        assertEquals("private image", env.images.get("http://server/media/u/1.jpg").bodyAsText())

        assertEquals(
            listOf(
                "http://server/media/u/1.jpg" to "Bearer access",
                "http://server/api/v1/auth/refresh" to null,
                "http://server/media/u/1.jpg" to "Bearer fresh",
            ),
            env.requests,
        )
        assertEquals("fresh", env.session.accessToken)
    }

    @Test
    fun imageStaysUnavailableWhenSessionCannotBeRefreshed() = runTest {
        val env = Env(validToken = "other", refreshStatus = HttpStatusCode.Unauthorized)

        assertEquals(HttpStatusCode.Unauthorized, env.images.get("http://server/media/u/1.jpg").status)

        // Запрос, одна попытка обновить токены, запрос гостем — и всё: зацикливаться незачем.
        assertEquals(3, env.requests.size)
        assertNull(env.requests.last().second)
        assertTrue(env.session.expired.value)
    }

    @Test
    fun catalogImageStaysVisibleAfterSessionEnds() = runTest {
        val env = Env(validToken = "other", refreshStatus = HttpStatusCode.Unauthorized)

        assertEquals("catalog image", env.images.get("http://server/media/catalog/1.jpg").bodyAsText())

        assertEquals(listOf("Bearer access", null, null), env.requests.map { it.second })
        assertNull(env.session.accessToken)
    }

    @Test
    fun temporaryRefreshFailureKeepsTheSession() = runTest {
        val env = Env(validToken = "other", refreshStatus = HttpStatusCode.ServiceUnavailable)

        assertFailsWith<ApiException> { env.images.get("http://server/media/catalog/1.jpg") }

        assertEquals("access", env.session.accessToken)
        assertEquals("refresh", env.session.refreshToken)
        assertFalse(env.session.expired.value)
    }
}
