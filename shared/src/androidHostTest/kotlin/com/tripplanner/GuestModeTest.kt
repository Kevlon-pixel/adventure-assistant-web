package com.tripplanner

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.LocalStore
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.PushRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.data.createHttpClient
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.UserUpdate
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** Приложением можно пользоваться без входа; вход переносит накопленное гостем в аккаунт. */
class GuestModeTest {
    private class NoPhotos : PhotoStore {
        override suspend fun save(bytes: ByteArray): String = error("not used")

        override suspend fun read(ref: String): ByteArray? = null

        override suspend fun delete(ref: String) = Unit

        override suspend fun clear() = Unit

        override fun displayUrl(ref: String): String = ref
    }

    /**
     * Слой данных без входа. Сервер-заглушка впускает любого: почта до «@» становится
     * id пользователя, [accountInterests] — интересы, уже записанные в его профиле.
     */
    private class Env(private val accountInterests: List<String> = emptyList(), private val online: Boolean = true) {
        val calls = mutableListOf<String>()
        val synced = mutableListOf<SyncRequest>()
        val profileUpdates = mutableListOf<UserUpdate>()
        private val settings = MapSettings()
        val session = SessionStore(settings).apply { serverUrl = "http://test" }
        val store = LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) })
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine { request ->
            val path = request.url.encodedPath.removePrefix("/api/v1")
            val body = request.body.toByteArray().decodeToString()
            calls += "${request.method.value} $path"
            when {
                path == "/auth/login" -> {
                    val id = body.substringAfter("\"email\":\"").substringBefore("@")
                    respond("""{"user":${user(id, accountInterests)},"tokens":$TOKENS}""", HttpStatusCode.OK, json)
                }
                !online -> respondError(HttpStatusCode.ServiceUnavailable)
                path == "/users/me" -> {
                    val update = AppJson.decodeFromString(UserUpdate.serializer(), body)
                    profileUpdates += update
                    respond(user(session.user.value!!.id, update.interests.orEmpty()), HttpStatusCode.OK, json)
                }
                path == "/sync" -> {
                    val sent = AppJson.decodeFromString(SyncRequest.serializer(), body)
                    synced += sent
                    val echo = SyncResponse(7, sent.trips, sent.items, sent.notes, emptyList(), emptyList())
                    respond(AppJson.encodeToString(SyncResponse.serializer(), echo), HttpStatusCode.OK, json)
                }
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
        private val api = Api(session, createHttpClient(engine))
        private val photos = NoPhotos()

        // Фоновая синхронизация отключена (область уже отменена): тест вызывает её сам.
        val sync = SyncManager(store, api, session, photos, CoroutineScope(Job().apply { cancel() }))
        val trips = TripRepository(store, sync)
        val auth = AuthRepository(session, api, store, sync, photos, PushRepository(api, session, settings))

        suspend fun tripTitles(): List<String> = trips.observeTrips().first().map { it.trip.title }

        private fun user(id: String, interests: List<String>) =
            """{"id":"$id","email":"$id@example.com","display_name":"Имя","role":"user",
                "interests":${interests.joinToString(",", "[", "]") { "\"$it\"" }}}"""

        private companion object {
            const val TOKENS = """{"access_token":"access","refresh_token":"refresh"}"""
        }
    }

    private val museum = Place(
        id = "place-1", name = "Музей янтаря", category = "museum", lat = 54.722, lon = 20.5226,
        visitDurationMin = 90, popularity = 0.8,
    )
    private val start = LocalDate(2027, 5, 1)

    @Test
    fun guestTripsStayOnDeviceUntilSignInMovesThemToTheAccount() = runTest {
        val env = Env()
        val tripId = env.trips.saveTrip(null, "Калининград", "", start, LocalDate(2027, 5, 2))
        env.trips.addPlace(tripId, museum, dayIndex = 0)
        env.trips.saveNote(null, tripId, "Купить билеты")

        // Без входа на сервер ничего не уходит, поездка живёт на устройстве.
        assertFalse(env.sync.syncNow())
        assertTrue(env.calls.isEmpty())
        assertEquals(listOf("Калининград"), env.tripTitles())

        env.auth.login("anna@example.com", "secret-password")
        assertTrue(env.sync.syncNow())

        // Вход поездку не стёр, а первая синхронизация отправила её в аккаунт целиком.
        assertEquals(listOf("Калининград"), env.tripTitles())
        val sent = env.synced.single()
        assertEquals("Калининград", sent.trips.single().title)
        assertEquals("place-1", sent.items.single().placeId)
        assertEquals("Купить билеты", sent.notes.single().text)
        assertFalse(env.store.hasDirty())
        assertEquals("anna", env.session.dataOwnerId)
    }

    @Test
    fun whatGuestDeletedLeavesNothingBehind() = runTest {
        val env = Env()
        val kept = env.trips.saveTrip(null, "Калининград", "", start, start)
        val dropped = env.trips.saveTrip(null, "Светлогорск", "", start, start)
        env.trips.addPlace(dropped, museum, dayIndex = 0)
        env.trips.saveNote(null, kept, "Лишняя заметка")
        val noteId = env.trips.observeNotes(kept).first().single().id

        env.trips.deleteTrip(dropped)
        env.trips.deleteNote(noteId)
        env.sync.syncNow()

        // Подтверждать удаление некому — метки удаления на устройстве не копятся.
        env.auth.login("anna@example.com", "secret-password")
        env.sync.syncNow()
        val sent = env.synced.single()
        assertEquals(listOf("Калининград"), sent.trips.map { it.title })
        assertTrue(sent.items.isEmpty() && sent.notes.isEmpty())
    }

    @Test
    fun guestInterestsAreKeptOnDeviceAndJoinTheAccountOnes() = runTest {
        val env = Env(accountInterests = listOf("park"))
        env.auth.updateInterests(listOf("museum", "park"))

        assertTrue(env.calls.isEmpty())
        assertEquals(listOf("museum", "park"), env.auth.interests.first())

        env.auth.login("anna@example.com", "secret-password")

        // К интересам аккаунта добавились выбранные гостем; на устройстве они больше не хранятся.
        assertEquals(listOf("park", "museum"), env.profileUpdates.single().interests)
        assertEquals(listOf("park", "museum"), env.auth.interests.first())
        assertTrue(env.session.guestInterests.value.isEmpty())
    }

    @Test
    fun guestInterestsSurviveFailedTransfer() = runTest {
        val env = Env(online = false)
        env.auth.updateInterests(listOf("museum"))

        env.auth.login("anna@example.com", "secret-password")

        // Вход состоялся, а интересы дождутся следующего входа.
        assertEquals("anna", env.session.user.value?.id)
        assertEquals(listOf("museum"), env.session.guestInterests.value)
    }

    @Test
    fun tripsOfAnExpiredSessionGoOnlyToTheSameAccount() = runTest {
        val env = Env()
        env.auth.login("anna@example.com", "secret-password")
        env.trips.saveTrip(null, "Калининград", "", start, start)
        // Вход истёк сам: пользователя нет, а его поездки ещё на устройстве.
        env.session.clear()
        assertEquals(listOf("Калининград"), env.tripTitles())

        env.auth.login("anna@example.com", "secret-password")
        assertEquals(listOf("Калининград"), env.tripTitles())

        env.session.clear()
        assertFalse(env.auth.login("boris@example.com", "secret-password"))
        assertTrue(env.auth.login("boris@example.com", "secret-password", discardUnsent = true))
        // В чужой аккаунт поездки попасть не должны.
        assertTrue(env.tripTitles().isEmpty())
        assertEquals("boris", env.session.dataOwnerId)
    }

    @Test
    fun anotherAccountDoesNotEraseUnsentEditsWithoutConsent() = runTest {
        val env = Env()
        env.auth.login("anna@example.com", "secret-password")
        env.session.expire()
        env.trips.saveTrip(null, "Калининград", "", start, start)
        env.calls.clear()

        assertFalse(env.auth.login("boris@example.com", "secret-password"))

        // Данные целы, нового входа нет ни на устройстве, ни на сервере.
        assertEquals(listOf("Калининград"), env.tripTitles())
        assertEquals("anna", env.session.dataOwnerId)
        assertNull(env.session.user.value)
        assertNull(env.session.accessToken)
        assertNull(env.session.refreshToken)
        assertEquals(listOf("POST /auth/login", "POST /auth/logout"), env.calls)

        // Регистрация спрашивает до запроса: лишний аккаунт на сервере не появляется.
        env.calls.clear()
        assertFalse(env.auth.register("vera@example.com", "secret-password", "Вера"))
        assertTrue(env.calls.isEmpty())

        // Прежний аккаунт забирает свои правки без вопросов.
        assertTrue(env.auth.login("anna@example.com", "secret-password"))
        assertEquals(listOf("Калининград"), env.tripTitles())
    }

    @Test
    fun anotherAccountSignsInAtOnceWhenNothingCanBeLost() = runTest {
        val env = Env()
        env.auth.login("anna@example.com", "secret-password")
        env.trips.saveTrip(null, "Калининград", "", start, start)
        env.sync.syncNow()
        env.session.expire()

        assertTrue(env.auth.login("boris@example.com", "secret-password"))

        assertTrue(env.tripTitles().isEmpty())
        assertEquals("boris", env.session.dataOwnerId)
        assertFalse(env.session.expired.value)
    }

    @Test
    fun logoutLeavesAnEmptyGuestDevice() = runTest {
        val env = Env()
        env.auth.updateInterests(listOf("museum"))
        env.auth.login("anna@example.com", "secret-password")
        env.trips.saveTrip(null, "Калининград", "", start, start)

        env.auth.logout()

        assertNull(env.session.user.value)
        assertNull(env.session.dataOwnerId)
        assertTrue(env.tripTitles().isEmpty())
        assertTrue(env.auth.interests.first().isEmpty())
        // Поездка ушла в аккаунт до выхода.
        assertEquals("Калининград", env.synced.first().trips.single().title)

        // Дальше устройством снова пользуется гость.
        env.trips.saveTrip(null, "Зеленоградск", "", start, start)
        assertEquals(listOf("Зеленоградск"), env.tripTitles())
    }
}
