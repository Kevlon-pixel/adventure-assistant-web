package com.tripplanner

import androidx.lifecycle.viewModelScope
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.AdminRepository
import com.tripplanner.data.Api
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.LocalStore
import com.tripplanner.data.MapArea
import com.tripplanner.data.MapPreferences
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.PushRepository
import com.tripplanner.data.ServerEnvironment
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.data.createHttpClient
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.AppJson
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import com.tripplanner.model.UserRole
import com.tripplanner.res.Res
import com.tripplanner.res.catalog_added_to_trip
import com.tripplanner.res.error_no_connection
import com.tripplanner.res.error_own_role
import com.tripplanner.res.error_wrong_credentials
import com.tripplanner.ui.AdminViewModel
import com.tripplanner.ui.AuthViewModel
import com.tripplanner.ui.CatalogViewModel
import com.tripplanner.ui.MapCamera
import com.tripplanner.ui.MapViewModel
import com.tripplanner.ui.PlaceEditViewModel
import com.tripplanner.ui.ProfileViewModel
import com.tripplanner.ui.RouteState
import com.tripplanner.ui.TripEditViewModel
import com.tripplanner.ui.TripViewModel
import com.tripplanner.ui.UsersViewModel
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.uiText
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate

/**
 * Модели экранов на настоящем слое данных (SQLite в памяти) и с сервером-заглушкой.
 * Проверяется то, что видит экран: состояние после действий пользователя и ответов сервера.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTest {
    // Всё, что модели запускают на главном потоке, встаёт в очередь тестового планировщика:
    // тест сам решает, когда этому выполниться, и сам двигает время.
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    private val models = mutableListOf<StateViewModel<*>>()

    /**
     * Запросы идут в настоящих фоновых потоках и возвращаются на главный. Пока хоть один не
     * закончен, подменять главный поток нельзя, поэтому модели сначала останавливаются.
     */
    @AfterTest
    fun tearDown() {
        runTest(dispatcher) { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    /** Модель, которую [tearDown] остановит после теста. */
    private fun <M : StateViewModel<*>> M.tracked(): M = also { models += it }

    private open class NoPhotos : PhotoStore {
        override suspend fun save(bytes: ByteArray): String = error("not used")

        override suspend fun read(ref: String): ByteArray? = null

        override suspend fun delete(ref: String) = Unit

        override suspend fun clear() = Unit

        override fun displayUrl(ref: String): String = ref
    }

    private class FakeOfflineMaps : OfflineMaps {
        val state = MutableStateFlow<OfflineMapState>(OfflineMapState.NotSaved)
        val downloaded = mutableListOf<Pair<MapArea, MapStyle>>()

        override fun observe(tripId: String): Flow<OfflineMapState> = state

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) {
            downloaded += area to style
        }

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    /**
     * Слой данных для теста. [server] отвечает на запросы: получает «МЕТОД путь» без
     * общей приставки и тело запроса, возвращает код и JSON либо null — «нет сети».
     */
    private class Env(
        private val photos: PhotoStore = NoPhotos(),
        private val server: (call: String, body: String) -> Pair<HttpStatusCode, String>?,
    ) {
        val calls = mutableListOf<String>()
        val session = SessionStore(MapSettings()).apply { serverUrl = "http://test" }
        val store = LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) })
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine { request -> answer(request) }
        private val api = Api(session, createHttpClient(engine))
        private val settings = MapSettings()

        // Фоновая синхронизация в тестах отключена: область уже отменена.
        val sync = SyncManager(store, api, session, photos, CoroutineScope(Job().apply { cancel() }))
        val trips = TripRepository(store, sync)
        val catalog = CatalogRepository(store, api)
        val admin = AdminRepository(api, session)
        val push = PushRepository(api, session, settings)
        val auth = AuthRepository(session, api, store, sync, photos, push)
        val offlineMaps = FakeOfflineMaps()
        val photoStore: PhotoStore = photos

        fun signIn(role: String = "user") {
            session.saveTokens(TokenPair("access", "refresh"))
            session.saveUser(User("user-1", "anna@example.com", "Анна", role))
        }

        private suspend fun MockRequestHandleScope.answer(request: HttpRequestData): HttpResponseData {
            val query = request.url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
            val call = "${request.method.value} ${request.url.encodedPath.removePrefix("/api/v1")}$query"
            calls += call
            val (status, body) = server(call, request.body.toByteArray().decodeToString()) ?: throw IOException("offline")
            return respond(body, status, json)
        }
    }

    private suspend fun <S> StateViewModel<S>.await(condition: (S) -> Boolean): S = state.first(condition)

    private fun place(id: String, name: String, lat: Double = 54.72, lon: Double = 20.52) =
        """{"id":"$id","name":"$name","category":"museum","lat":$lat,"lon":$lon,
            "visit_duration_min":90,"popularity":0.7,"images":[],"is_published":true}"""

    private val categories = """[{"id":2,"slug":"museum","name":"Музеи","default_visit_min":90}]"""
    private val cities = """[{"name":"Калининград","lat":54.71,"lon":20.51,"places_count":2}]"""
    private val ok = HttpStatusCode.OK

    // --- Вход ---

    @Test
    fun wrongPasswordIsExplainedAndFormStaysEditable() = runTest(dispatcher) {
        val env = Env { _, _ -> HttpStatusCode.Unauthorized to """{"detail":"Invalid email or password"}""" }
        val model = AuthViewModel(env.auth, env.session).tracked()
        model.edit { copy(email = "anna@example.com", password = "wrong-password") }

        model.submit()
        val state = model.await { !it.loading && it.error != null }

        // Английский текст сервера показан по-русски — из ресурсов приложения.
        assertEquals(uiText(Res.string.error_wrong_credentials), state.error)
        assertTrue(state.canSubmit)
        assertNull(env.session.user.value)
    }

    @Test
    fun lateProfileDoesNotBringTheUserBackAfterLogout() = runTest(dispatcher) {
        lateinit var env: Env
        env = Env { call, _ ->
            // Пока сервер отвечал, пользователь вышел.
            if (call == "GET /users/me") env.session.clear()
            ok to """{"id":"user-1","email":"anna@example.com","display_name":"Анна","role":"admin"}"""
        }.apply { signIn() }

        env.auth.refreshProfile()
        assertEquals(listOf("GET /users/me"), env.calls)
        assertNull(env.session.user.value)

        // Вошёл другой: чужой ответ его профиль не заменяет.
        val other = User("user-2", "oleg@example.com", "Олег", "user")
        env = Env { _, _ ->
            env.session.saveUser(other)
            ok to """{"id":"user-1","email":"anna@example.com","display_name":"Анна","role":"admin"}"""
        }.apply { signIn() }
        env.auth.refreshProfile()
        assertEquals(other, env.session.user.value)
    }

    @Test
    fun serverAddressAppliesAtOnceWithoutSignIn() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val model = AuthViewModel(env.auth, env.session).tracked()
        // Гостю вход перенесёт поездки с устройства — экран об этом предупреждает.
        assertTrue(model.state.value.adoptsGuestData)

        model.edit { copy(serverDraft = "192.168.1.10:8000") }
        assertFalse(model.state.value.canSaveServer)
        model.edit { copy(serverDraft = " https://test.example.org/ ") }
        model.saveServer()

        val state = model.await { it.serverDraft == null }
        assertEquals("https://test.example.org", state.serverUrl)
        // Каталог и маршруты гостя идут уже с нового сервера.
        assertEquals("https://test.example.org", env.session.serverUrl)
        assertFalse(state.done)
    }

    @Test
    fun successfulSignInClosesTheScreen() = runTest(dispatcher) {
        val env = Env { call, _ ->
            if (call.startsWith("POST /auth/login")) {
                ok to """{"user":{"id":"user-1","email":"anna@example.com","display_name":"Анна","role":"user",
                    "interests":[]},"tokens":{"access_token":"access","refresh_token":"refresh"}}"""
            } else {
                null
            }
        }
        val model = AuthViewModel(env.auth, env.session).tracked()
        model.edit { copy(email = "anna@example.com", password = "secret-password") }

        model.submit()

        assertTrue(model.await { it.done }.done)
        assertEquals("user-1", env.session.user.value?.id)
    }

    @Test
    fun signInToAnotherAccountAsksBeforeLosingEdits() = runTest(dispatcher) {
        val env = Env { call, _ ->
            if (call.startsWith("POST /auth/login")) {
                ok to """{"user":{"id":"user-2","email":"boris@example.com","display_name":"Борис","role":"user",
                    "interests":[]},"tokens":{"access_token":"access","refresh_token":"refresh"}}"""
            } else {
                null
            }
        }
        env.session.dataOwnerId = "user-1"
        env.trips.saveTrip(null, "Калининград", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 1))
        val model = AuthViewModel(env.auth, env.session).tracked()
        model.edit { copy(email = "boris@example.com", password = "secret-password") }

        model.submit()
        assertFalse(model.await { it.confirmingDiscard }.done)
        assertNull(env.session.user.value)
        assertEquals(1, env.trips.observeTrips().first().size)

        model.submit(discardUnsent = true)
        assertFalse(model.await { it.done }.confirmingDiscard)
        assertEquals("user-2", env.session.user.value?.id)
        assertTrue(env.trips.observeTrips().first().isEmpty())
    }

    @Test
    fun noConnectionOnLoginIsReported() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val model = AuthViewModel(env.auth, env.session).tracked()
        model.edit { copy(email = "anna@example.com", password = "secret-password") }

        model.submit()

        assertEquals(uiText(Res.string.error_no_connection), model.await { it.error != null }.error)
    }

    // --- Поездка ---

    @Test
    fun savedTripClosesTheForm() = runTest(dispatcher) {
        val env = Env { _, _ -> null }.apply { signIn() }
        val id = env.trips.saveTrip(null, "Отпуск", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 1))
        val model = TripEditViewModel(id, env.trips, today = LocalDate(2026, 12, 1)).tracked()
        assertFalse(model.state.value.canSave)
        assertEquals("Отпуск", model.await { it.ready }.title)

        model.edit { copy(title = " Калининград ", endDate = LocalDate(2027, 5, 3)) }
        model.save()
        val saved = model.await { it.savedTripId != null }.savedTripId!!

        // Экран узнаёт о сохранении из состояния; поездка уже в базе, сеть для этого не нужна.
        assertEquals(id, saved)
        val trip = env.trips.observeTrip(saved).first()!!
        assertEquals("Калининград", trip.title)
        assertEquals(LocalDate(2027, 5, 1) to LocalDate(2027, 5, 3), trip.startDate to trip.endDate)
    }

    @Test
    fun tripFormKeepsServerLimits() = runTest(dispatcher) {
        val env = Env { _, _ -> null }.apply { signIn() }
        val id = env.trips.saveTrip(null, "Отпуск", null, LocalDate(2027, 1, 1), LocalDate(2027, 1, 1))
        val model = TripEditViewModel(id, env.trips, today = LocalDate(2026, 12, 1)).tracked()
        model.await { it.ready }

        model.setTitle("я".repeat(250))
        assertEquals(200, model.state.value.title.length)
        assertTrue(model.state.value.canSave)

        // 366 дней — можно, 367 — уже нет: сервер не примет пункт последнего дня.
        model.edit { copy(endDate = LocalDate(2028, 1, 1)) }
        assertTrue(model.state.value.canSave)
        model.edit { copy(endDate = LocalDate(2028, 1, 2)) }
        assertTrue(model.state.value.tooLong)
        assertFalse(model.state.value.canSave)
    }

    @Test
    fun logoutAsksBeforeLosingUnsentEdits() = runTest(dispatcher) {
        val env = Env { _, _ -> null }.apply { signIn() }
        env.trips.saveTrip(null, "Калининград", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 1))
        val model = ProfileViewModel(
            env.auth, env.catalog, env.push, MapPreferences(MapSettings()), env.session, env.trips,
        ).tracked()

        model.logout()
        assertFalse(model.await { it.confirmingDiscard }.loggingOut)
        assertEquals("user-1", env.session.user.value?.id)

        model.stay()
        assertFalse(model.state.value.confirmingDiscard)
        assertEquals(1, env.trips.observeTrips().first().size)

        model.logout(discardUnsent = true)
        model.await { it.user == null && !it.loggingOut }
        assertTrue(env.trips.observeTrips().first().isEmpty())
    }

    @Test
    fun serverSwitchAsksBeforeLosingUnsentEdits() = runTest(dispatcher) {
        val env = Env { _, _ -> null }.apply { signIn("admin") }
        env.trips.saveTrip(null, "Калининград", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 1))
        val target = ServerEnvironment("Тестовый", "https://test.example.org")
        val model = AdminViewModel(env.auth, env.session, backgroundScope, listOf(target)).tracked()

        model.switchTo(target)
        assertEquals(target, model.await { it.unsentFor != null }.unsentFor)
        assertFalse(model.state.value.switching)
        assertEquals("http://test", env.session.serverUrl)

        model.switchTo(target, discardUnsent = true)
        env.session.user.first { it == null }
        assertEquals("https://test.example.org", env.session.serverUrl)
    }

    @Test
    fun tripScreenFollowsDatabaseAndBuildsRouteOfTheDay() = runTest(dispatcher) {
        val env = Env { call, _ ->
            when {
                call.startsWith("POST /routes") -> ok to """{"profile":"foot","distance_m":1200.0,"duration_s":900.0,
                    "geometry":{"type":"LineString","coordinates":[[20.52,54.72],[20.53,54.73]]},
                    "legs":[{"distance_m":1200.0,"duration_s":900.0}],"approximate":false}"""
                else -> null
            }
        }.apply { signIn() }
        val tripId = env.trips.saveTrip(null, "Калининград", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 2))
        val model = TripViewModel(tripId, env.trips, env.catalog, env.photoStore, env.offlineMaps, backgroundScope).tracked()

        assertEquals(2, model.await { it.trip != null }.days.size)
        // В дне одна точка — маршрут строить не из чего, сервер не спрашивается.
        env.trips.addPlace(tripId, museum, dayIndex = 0)
        assertEquals(RouteState.None, model.await { it.dayItems?.size == 1 }.route)
        assertTrue(env.calls.none { it.startsWith("POST /routes") })

        env.trips.addPlace(tripId, gate, dayIndex = 0)
        val route = assertIs<RouteState.Ready>(model.await { it.route is RouteState.Ready }.route)
        assertEquals(1200.0, route.route.distanceM)

        // Карта без сети сохраняется для области всей поездки, с полями вокруг точек.
        model.downloadMap(MapStyle.Dark)
        runCurrent()
        val (area, style) = env.offlineMaps.downloaded.single()
        assertTrue(area.contains(model.state.value.mapBounds!!))
        assertEquals(MapStyle.Dark, style)

        // Поездку удалили — экрану пора закрыться.
        model.delete()
        assertTrue(model.await { it.missing }.missing)
    }

    @Test
    fun noteDraftIsSentAndCleared() = runTest(dispatcher) {
        val env = Env { _, _ -> null }.apply { signIn() }
        val tripId = env.trips.saveTrip(null, "Калининград", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 1))
        val model = TripViewModel(tripId, env.trips, env.catalog, env.photoStore, env.offlineMaps, backgroundScope).tracked()
        assertFalse(model.state.value.canSendDraft)

        // Предел сервера — 20 000 символов: лишнее в поле не попадает.
        model.setDraftText("я".repeat(20_001))
        assertEquals(20_000, model.state.value.draftText.length)

        model.setDraftText("Купить билеты")
        model.sendDraft()

        val state = model.await { it.notes?.size == 1 }
        assertEquals("Купить билеты", state.notes!!.single().text)
        assertEquals("", state.draftText)

        // Правка в окне: отмена ничего не меняет, сохранение — меняет.
        model.startNoteEdit(state.notes!!.single())
        model.setNoteText("Не то")
        model.cancelNoteEdit()
        assertNull(model.state.value.noteEdit)
        model.startNoteEdit(state.notes!!.single())
        model.setNoteText("Купить билеты заранее")
        model.saveNoteEdit()
        assertEquals("Купить билеты заранее", model.await { it.notes?.single()?.text != "Купить билеты" }.notes!!.single().text)
    }

    @Test
    fun openNoteEditFollowsPhotosUploadedMeanwhile() = runTest(dispatcher) {
        val deleted = mutableListOf<String>()
        val photos = object : NoPhotos() {
            override suspend fun read(ref: String) = byteArrayOf(1)

            override suspend fun delete(ref: String) {
                deleted += ref
            }
        }
        var uploads = 0
        val env = Env(photos) { call, body ->
            when {
                call.startsWith("POST /uploads") -> ok to """{"url":"/media/${++uploads}.jpg"}"""
                call.startsWith("POST /sync") -> {
                    val sent = AppJson.decodeFromString(SyncRequest.serializer(), body)
                    val echo = SyncResponse(1, sent.trips, sent.items, sent.notes, emptyList(), emptyList())
                    ok to AppJson.encodeToString(SyncResponse.serializer(), echo)
                }
                else -> null
            }
        }.apply { signIn() }
        val tripId = env.trips.saveTrip(null, "Калининград", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 1))
        env.trips.saveNote(null, tripId, "Закат", listOf("local:a.jpg", "local:b.jpg"))
        val model = TripViewModel(tripId, env.trips, env.catalog, env.photoStore, env.offlineMaps, backgroundScope).tracked()
        model.startNoteEdit(model.await { it.notes?.size == 1 }.notes!!.single())
        model.setNoteText("Закат на косе")

        assertTrue(env.sync.syncNow())

        // Файлы уже стёрты — окно показывает снимки с сервера, набранный текст на месте.
        val edit = model.await { it.noteEdit?.photos == listOf("/media/1.jpg", "/media/2.jpg") }.noteEdit!!
        assertEquals("Закат на косе", edit.text)
        assertEquals(listOf("local:a.jpg", "local:b.jpg"), deleted)

        model.removeNotePhoto("local:a.jpg")
        model.saveNoteEdit()
        val saved = model.await { it.notes?.single()?.text == "Закат на косе" }.notes!!.single()
        assertEquals(listOf("/media/2.jpg"), saved.photos)
    }

    // --- Каталог ---

    // --- Карта ---

    @Test
    fun mapShowsPlacesOfTheVisibleArea() = runTest(dispatcher) {
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /categories") -> ok to categories
                call.startsWith("GET /cities") -> ok to cities
                "categories=museum" in call ->
                    ok to """{"items":[${place("p-1", "Музей янтаря")},${place("p-2", "Музей океана")}],"total":2}"""
                call.startsWith("GET /places") -> ok to """{"items":[${place("p-1", "Музей янтаря")}],"total":320}"""
                else -> null
            }
        }
        val model = MapViewModel(env.catalog).tracked()

        // Карта открывается над самым насыщенным городом; мест не спрашивает, пока не показана.
        val opened = model.await { it.camera.value != null }
        assertEquals(GeoPoint(54.71, 20.51), opened.camera.value!!.center)
        fun placeCalls() = env.calls.filter { it.startsWith("GET /places") }.map { it.replace("%2C", ",") }
        assertTrue(placeCalls().isEmpty())

        val area = MapArea(west = 20.4, south = 54.6, east = 20.6, north = 54.8)
        model.onMove(GeoPoint(54.7, 20.5), 13.0, area)
        // Карту двигают рывками — запрос уходит, когда она постояла на месте.
        runCurrent()
        assertTrue(placeCalls().isEmpty())
        advanceTimeBy(MapViewModel.MOVE_DEBOUNCE_MS + 50)
        val shown = model.await { it.places.isNotEmpty() }
        assertTrue("bbox=20.400000,54.600000,20.600000,54.800000" in placeCalls().single(), placeCalls().single())
        assertTrue("limit=${MapViewModel.LIMIT}" in placeCalls().single())
        // Мест на участке больше, чем показано, — экран подскажет приблизить карту.
        assertTrue(shown.partial)
        // Положение запомнено: с него карта откроется при возврате на вкладку.
        assertEquals(MapCamera(GeoPoint(54.7, 20.5), 13.0), shown.camera.value)

        // Карта не сдвинулась — сервер не дёргается.
        model.onMove(GeoPoint(54.7, 20.5), 13.0, area)
        advanceTimeBy(MapViewModel.MOVE_DEBOUNCE_MS + 50)
        assertEquals(1, placeCalls().size)

        // Фильтр применяется к тому же участку сразу, без паузы.
        model.toggleCategory("museum")
        val filtered = model.await { it.places.size == 2 }
        assertTrue("categories=museum" in placeCalls().last() && "bbox=" in placeCalls().last())
        assertFalse(filtered.partial)
    }

    @Test
    fun mapReportsLoadFailureOnceNotOnEveryMove() = runTest(dispatcher) {
        var online = true
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /cities") -> ok to cities
                !online -> null
                call.startsWith("GET /places") -> ok to """{"items":[${place("p-1", "Музей янтаря")}],"total":1}"""
                else -> null
            }
        }
        val model = MapViewModel(env.catalog).tracked()
        model.await { it.camera.value != null }
        model.onMove(GeoPoint(54.7, 20.5), 13.0, MapArea(20.4, 54.6, 20.6, 54.8))
        advanceTimeBy(MapViewModel.MOVE_DEBOUNCE_MS + 50)
        model.await { it.places.isNotEmpty() }

        online = false
        model.onMove(GeoPoint(54.8, 20.5), 13.0, MapArea(20.4, 54.7, 20.6, 54.9))
        advanceTimeBy(MapViewModel.MOVE_DEBOUNCE_MS + 50)
        val failed = model.await { it.message != null }
        // Уже показанные места остаются на карте.
        assertEquals(1, failed.places.size)
        model.messageShown()

        // Следующий сдвиг без сети о том же сбое не напоминает. Ждём конца самой загрузки:
        // до её сбоя сообщения нет и так.
        model.onMove(GeoPoint(54.9, 20.5), 13.0, MapArea(20.4, 54.8, 20.6, 55.0))
        model.viewModelScope.coroutineContext.job.children.last().join()
        assertEquals(3, env.calls.count { it.startsWith("GET /places") })
        assertNull(model.state.value.message)
    }

    @Test
    fun categoryFilterIsAppliedAndReset() = runTest(dispatcher) {
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /categories") -> ok to categories
                call.startsWith("GET /places") -> ok to """{"items":[${place("p-1", "Музей янтаря")}],"total":1}"""
                else -> null
            }
        }
        val model = CatalogViewModel(env.catalog, env.trips).tracked()
        model.await { !it.places.loading }

        model.toggleCategory("museum")
        model.toggleCategory("park")
        runCurrent()
        model.await { !it.places.loading }
        // Выбранные категории уходят в запрос; выдача перечитывается сразу, без паузы поиска.
        val filtered = env.calls.last()
        assertTrue("museum" in filtered && "park" in filtered, filtered)

        // «Сбросить» снимает все фильтры одним запросом.
        val before = env.calls.size
        model.clearCategories()
        runCurrent()
        val reset = model.await { !it.places.loading }
        assertTrue(reset.selected.isEmpty())
        assertEquals(1, env.calls.size - before)
        assertFalse("categories=" in env.calls.last())
        // Сбрасывать нечего — сервер не дёргается.
        model.clearCategories()
        assertEquals(1, env.calls.size - before)
    }

    @Test
    fun catalogSearchIsDebouncedAndPaged() = runTest(dispatcher) {
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /categories") -> ok to categories
                "offset=30" in call -> ok to """{"items":[${place("p-31", "Музей 31")}],"total":31}"""
                call.startsWith("GET /places") -> {
                    val items = (1..30).joinToString(",") { place("p-$it", "Музей $it") }
                    ok to """{"items":[$items],"total":31}"""
                }
                else -> null
            }
        }
        val model = CatalogViewModel(env.catalog, env.trips).tracked()

        val first = model.await { !it.places.loading }
        assertEquals(30, first.places.items.size)
        assertTrue(first.places.canLoadMore)
        assertEquals("Музеи", first.categoryName("museum"))

        model.loadMore()
        val all = model.await { it.places.items.size == 31 }
        assertFalse(all.places.canLoadMore)

        // Пока пользователь печатает, сервер не дёргается; запрос уходит после паузы.
        val before = env.calls.size
        model.onQueryChange("я")
        model.onQueryChange("ян")
        model.onQueryChange("янтарь")
        assertEquals(before, env.calls.size)
        advanceTimeBy(500)
        model.await { !it.places.loading }
        assertEquals(1, env.calls.size - before)
        assertTrue("q=" in env.calls.last())
        assertTrue(model.state.value.hasFilters)
    }

    @Test
    fun catalogFailureIsShownAndRetryRecovers() = runTest(dispatcher) {
        var online = false
        val env = Env { call, _ ->
            when {
                !online -> null
                call.startsWith("GET /categories") -> ok to categories
                else -> ok to """{"items":[${place("p-1", "Музей янтаря")}],"total":1}"""
            }
        }
        val model = CatalogViewModel(env.catalog, env.trips).tracked()

        // Дожидаемся конца обеих загрузок: повтор не трогает ту, что ещё идёт.
        val failed = model.await { !it.places.loading && !it.categoriesLoading }
        assertEquals(uiText(Res.string.error_no_connection), failed.places.error)
        assertTrue(failed.places.items.isEmpty())

        online = true
        model.retry()
        val recovered = model.await { it.places.items.isNotEmpty() }
        assertNull(recovered.places.error)
        // Новая попытка — новый отсчёт ожидания у скелетона.
        assertTrue(recovered.places.attempt > failed.places.attempt)
        assertEquals("Музеи", model.await { it.categories != null }.categoryName("museum"))
    }

    @Test
    fun placeAddedToTripIsConfirmedWithMessage() = runTest(dispatcher) {
        val env = Env { _, _ -> null }.apply { signIn() }
        val tripId = env.trips.saveTrip(null, "Калининград", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 1))
        val model = CatalogViewModel(env.catalog, env.trips).tracked()

        model.addToTrip(museum, tripId, dayIndex = 0)

        val message = model.await { it.message != null }.message
        assertEquals(uiText(Res.string.catalog_added_to_trip, "Музей янтаря"), message)
        assertEquals(listOf("Музей янтаря"), env.trips.observeItems(tripId).first().map { it.place?.name })
        model.messageShown()
        assertNull(model.state.value.message)
    }

    // --- Управление ---

    @Test
    fun newPlaceCannotBeSavedUntilPointIsChosen() = runTest(dispatcher) {
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /categories") -> ok to categories
                call.startsWith("GET /cities") -> ok to cities
                call == "POST /places" -> HttpStatusCode.Created to place("p-9", "Рыбная деревня")
                else -> null
            }
        }.apply { signIn("moderator") }
        val model = PlaceEditViewModel(null, env.catalog).tracked()
        val setup = model.await { it.setup.value != null }.setup.value!!
        // Карта открывается над городом, но точкой места это ещё не считается.
        assertEquals(GeoPoint(54.71, 20.51), setup.mapStart)

        model.edit { copy(name = "Рыбная деревня", category = setup.categories.single()) }
        assertFalse(model.state.value.canSave)
        // Дрожание карты на доли сантиметра — не выбор точки.
        model.onMapMoved(GeoPoint(54.71 + 1e-9, 20.51))
        assertNull(model.state.value.form.point)
        model.onMapMoved(GeoPoint(54.705, 20.516))
        assertTrue(model.state.value.canSave)

        model.save()

        assertTrue(model.await { it.finished }.finished)
        assertTrue("POST /places" in env.calls)
    }

    @Test
    fun refusedSaveKeepsTheFormOpen() = runTest(dispatcher) {
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /categories") -> ok to categories
                call.startsWith("GET /places/") -> ok to place("p-1", "Музей янтаря")
                else -> HttpStatusCode.Forbidden to """{"detail":"Insufficient permissions"}"""
            }
        }.apply { signIn("moderator") }
        val model = PlaceEditViewModel("p-1", env.catalog).tracked()
        assertEquals("Музей янтаря", model.await { it.setup.value != null }.form.name)
        // Время на посещение совпало с типовым для категории — своего у места нет.
        assertEquals("", model.state.value.form.visitMinutes)

        model.save()

        val state = model.await { it.message != null }
        assertFalse(state.finished)
        assertFalse(state.saving)
        assertIs<UiText.Resource>(state.message)
    }

    @Test
    fun roleChangeUpdatesTheListAndRefusalIsExplained() = runTest(dispatcher) {
        var refuse = false
        fun user(id: String, role: String) =
            """{"id":"$id","email":"$id@example.com","display_name":"Имя","role":"$role","interests":[]}"""
        val env = Env { call, body ->
            when {
                call.startsWith("GET /admin/users") -> ok to "[${user("user-1", "admin")},${user("user-2", "user")}]"
                refuse -> HttpStatusCode.Conflict to """{"detail":"Administrators cannot demote themselves"}"""
                else -> ok to user("user-2", body.substringAfter("\"role\":\"").substringBefore("\""))
            }
        }.apply { signIn("admin") }
        val model = UsersViewModel(env.admin, env.session).tracked()
        val listed = model.await { !it.users.loading }
        assertEquals("user-1", listed.ownId)

        model.setRole(listed.users.items[1], UserRole.Moderator)
        val changed = model.await { it.users.items[1].knownRole == UserRole.Moderator }
        assertTrue(changed.users.items[1].canEditCatalog)

        refuse = true
        model.setRole(changed.users.items[0], UserRole.User)
        assertEquals(uiText(Res.string.error_own_role), model.await { it.message != null }.message)
        assertTrue(model.state.value.users.items[0].isAdmin)
    }

    private val museum = com.tripplanner.model.Place(
        id = "place-1", name = "Музей янтаря", category = "museum", lat = 54.7220, lon = 20.5226,
        visitDurationMin = 90, popularity = 0.9,
    )
    private val gate = museum.copy(id = "place-2", name = "Королевские ворота", lat = 54.7141, lon = 20.5336)
}
