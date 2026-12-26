package com.tripplanner

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.AdminRepository
import com.tripplanner.data.Api
import com.tripplanner.data.ApiException
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.LocalStore
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.PushRepository
import com.tripplanner.data.ServerEnvironment
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.data.createHttpClient
import com.tripplanner.data.parseEnvironments
import com.tripplanner.data.serverTitle
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.AppJson
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import com.tripplanner.model.UserRole
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** Панель администратора: окружения сборки, пользователи и роли, переход на другой сервер. */
class AdminTest {
    private class NoPhotos : PhotoStore {
        var cleared = false

        override suspend fun save(bytes: ByteArray): String = error("not used")

        override suspend fun read(ref: String): ByteArray? = null

        override suspend fun delete(ref: String) = Unit

        override suspend fun clear() {
            cleared = true
        }

        override fun displayUrl(ref: String): String = ref
    }

    /** Слой данных с сервером-заглушкой; запоминает, куда и что уходило. */
    private class Env(private val refuse: String? = null) {
        val calls = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        val settings = MapSettings()
        val session = SessionStore(settings).apply {
            serverUrl = "http://old-server"
            saveTokens(TokenPair("access", "refresh"))
            saveUser(User("admin-1", "admin@example.com", "Анна", "admin"))
        }
        val store = LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) })
        val photos = NoPhotos()
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine { request ->
            calls += "${request.method.value} ${request.url}"
            bodies += request.body.toByteArray().decodeToString()
            val path = request.url.encodedPath
            when {
                refuse != null -> respond("""{"detail":"$refuse"}""", HttpStatusCode.Conflict, json)
                path.endsWith("/admin/users") -> respond("[${user("user-2", "user")}]", HttpStatusCode.OK, json)
                path.endsWith("/role") -> {
                    val id = path.substringAfter("/admin/users/").substringBefore("/role")
                    val role = bodies.last().substringAfter("\"role\":\"").substringBefore("\"")
                    respond(user(id, role), HttpStatusCode.OK, json)
                }
                // Как и настоящий сервер, возвращает принятые строки: без этого они не считаются отправленными.
                path.endsWith("/sync") -> {
                    val sent = AppJson.decodeFromString(SyncRequest.serializer(), bodies.last())
                    val echo = SyncResponse(1, sent.trips, sent.items, sent.notes, emptyList(), emptyList())
                    respond(AppJson.encodeToString(SyncResponse.serializer(), echo), HttpStatusCode.OK, json)
                }
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
        private val api = Api(session, createHttpClient(engine))
        private val sync = SyncManager(store, api, session, photos, CoroutineScope(Job().apply { cancel() }))
        val trips = TripRepository(store, sync)
        val admin = AdminRepository(api, session)
        val auth = AuthRepository(session, api, store, sync, photos, PushRepository(api, session, settings))

        private fun user(id: String, role: String) =
            """{"id":"$id","email":"$id@example.com","display_name":"Имя","role":"$role","interests":[]}"""
    }

    @Test
    fun environmentsAreReadFromBuildList() {
        val raw = """
            # Серверы проекта
            Боевой = https://api.example.org/
            Тестовый=https://test.example.org; Локальный=http://10.0.2.2:8000

            Без адреса=
            =https://no-name.example.org
            Не адрес=ftp://files.example.org
            Дубль боевого=https://api.example.org
        """.trimIndent()

        assertEquals(
            listOf(
                ServerEnvironment("Боевой", "https://api.example.org"),
                ServerEnvironment("Тестовый", "https://test.example.org"),
                ServerEnvironment("Локальный", "http://10.0.2.2:8000"),
            ),
            parseEnvironments(raw),
        )
        assertTrue(parseEnvironments("").isEmpty())
    }

    @Test
    fun serverIsNamedWhenItIsAKnownEnvironment() {
        val environments = listOf(ServerEnvironment("Тестовый", "https://test.example.org"))
        assertEquals("Тестовый", serverTitle("https://test.example.org/", environments))
        // Адрес, введённый вручную, показывается как есть.
        assertEquals("http://192.168.0.5:8000", serverTitle("http://192.168.0.5:8000", environments))
    }

    @Test
    fun usersAreSearchedOnServer() = runTest {
        val env = Env()

        val users = env.admin.users(" анна ", limit = 50, offset = 100)

        assertEquals("user-2", users.single().id)
        val url = env.calls.single()
        assertTrue(url.startsWith("GET http://old-server/api/v1/admin/users?"), url)
        assertTrue("limit=50" in url && "offset=100" in url, url)
        // Запрос обрезается по краям и кодируется.
        assertTrue("q=%D0%B0%D0%BD%D0%BD%D0%B0" in url, url)
    }

    @Test
    fun roleIsChangedOnServer() = runTest {
        val env = Env()

        val updated = env.admin.setRole("user-2", UserRole.Moderator)

        assertEquals("PATCH http://old-server/api/v1/admin/users/user-2/role", env.calls.single())
        assertEquals("""{"role":"moderator"}""", env.bodies.single())
        assertEquals(UserRole.Moderator, updated.knownRole)
        assertTrue(updated.canEditCatalog)
        assertFalse(updated.isAdmin)
        // Роль меняли другому — свой профиль на устройстве прежний.
        assertTrue(env.session.user.value!!.isAdmin)
    }

    @Test
    fun serverRefusalToChangeRoleIsReported() = runTest {
        val env = Env(refuse = "Administrators cannot demote themselves")

        val error = assertFailsWith<ApiException> { env.admin.setRole("admin-1", UserRole.User) }

        assertEquals("Administrators cannot demote themselves", error.message)
        assertTrue(env.session.user.value!!.isAdmin)
    }

    @Test
    fun unknownRoleGivesNoRights() {
        val user = User("id", "a@example.com", "Анна", "auditor")
        assertNull(user.knownRole)
        assertFalse(user.canEditCatalog)
        assertFalse(user.isAdmin)
    }

    @Test
    fun switchingServerEndsSessionAndKeepsNothingFromOldServer() = runTest {
        val env = Env()
        env.trips.saveTrip(null, "Калининград", "", LocalDate(2027, 5, 1), LocalDate(2027, 5, 3))

        assertTrue(env.auth.switchServer("https://test.example.org/"))

        // Несинхронизированная поездка успела уйти на прежний сервер.
        assertEquals("POST http://old-server/api/v1/sync", env.calls.first())
        assertTrue("Калининград" in env.bodies.first())
        assertTrue(env.calls.all { "old-server" in it }, env.calls.toString())
        // Вход завершён и на прежнем сервере: его токен обновления больше не действует.
        val logout = env.calls.indexOf("POST http://old-server/api/v1/auth/logout")
        assertTrue(logout > 0, env.calls.toString())
        assertEquals("""{"refresh_token":"refresh"}""", env.bodies[logout])
        // Сессия закрыта, данные прежнего сервера стёрты, адрес уже новый.
        assertNull(env.session.user.value)
        assertNull(env.session.accessToken)
        assertEquals("https://test.example.org", env.session.serverUrl)
        assertTrue(env.trips.observeTrips().first().isEmpty())
        assertTrue(env.photos.cleared)
    }
}
