package com.tripplanner

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.AdminRepository
import com.tripplanner.data.Api
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.LocalStore
import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.PushRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.data.createHttpClient
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import com.tripplanner.model.UserRole
import com.tripplanner.res.Res
import com.tripplanner.res.catalog_added_to_trip
import com.tripplanner.res.error_no_connection
import com.tripplanner.res.error_own_role
import com.tripplanner.res.error_wrong_credentials
import com.tripplanner.ui.AuthViewModel
import com.tripplanner.ui.CatalogViewModel
import com.tripplanner.ui.MapCamera
import com.tripplanner.ui.MapViewModel
import com.tripplanner.ui.PlaceEditViewModel
import com.tripplanner.ui.PlanViewModel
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private class NoPhotos : PhotoStore {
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
    private class Env(private val server: (call: String, body: String) -> Pair<HttpStatusCode, String>?) {
        val calls = mutableListOf<String>()
        val session = SessionStore(MapSettings()).apply { serverUrl = "http://test" }
        val store = LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) })
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine { request -> answer(request) }
        private val api = Api(session, createHttpClient(engine))
        private val photos = NoPhotos()
        private val settings = MapSettings()

        // Фоновая синхронизация в тестах отключена: область уже отменена.
        private val sync = SyncManager(store, api, session, photos, CoroutineScope(Job().apply { cancel() }))
        val trips = TripRepository(store, sync, photos)
        val catalog = CatalogRepository(store, api)
        val admin = AdminRepository(api, session)
        val auth = AuthRepository(session, api, store, sync, photos, PushRepository(api, session, settings))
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
        val model = AuthViewModel(env.auth, env.session)
        model.edit { copy(email = "anna@example.com", password = "wrong-password") }

        model.submit()
        val state = model.await { !it.loading && it.error != null }

        // Английский текст сервера показан по-русски — из ресурсов приложения.
        assertEquals(uiText(Res.string.error_wrong_credentials), state.error)
        assertTrue(state.canSubmit)
        assertNull(env.session.user.value)
    }

    @Test
    fun serverAddressAppliesAtOnceWithoutSignIn() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val model = AuthViewModel(env.auth, env.session)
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
        val model = AuthViewModel(env.auth, env.session)
        model.edit { copy(email = "anna@example.com", password = "secret-password") }

        model.submit()

        assertTrue(model.await { it.done }.done)
        assertEquals("user-1", env.session.user.value?.id)
    }

    @Test
    fun noConnectionOnLoginIsReported() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val model = AuthViewModel(env.auth, env.session)
        model.edit { copy(email = "anna@example.com", password = "secret-password") }

        model.submit()

        assertEquals(uiText(Res.string.error_no_connection), model.await { it.error != null }.error)
    }

    // --- Поездка ---

    @Test
    fun savedTripClosesTheForm() = runTest(dispatcher) {
        val env = Env { _, _ -> null }.apply { signIn() }
        val model = TripEditViewModel(null, env.trips, start = LocalDate(2027, 5, 1))
        assertFalse(model.state.value.canSave)

        model.edit { copy(title = " Калининград ") }
        model.save()
        val saved = model.await { it.savedTripId != null }.savedTripId!!

        // Экран узнаёт о сохранении из состояния; поездка уже в базе, сеть для этого не нужна.
        val trip = env.trips.observeTrip(saved).first()!!
        assertEquals("Калининград", trip.title)
        assertEquals(LocalDate(2027, 5, 1) to LocalDate(2027, 5, 3), trip.startDate to trip.endDate)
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
        val model = TripViewModel(tripId, env.trips, env.catalog, env.photoStore, env.offlineMaps, backgroundScope)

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
        val model = TripViewModel(tripId, env.trips, env.catalog, env.photoStore, env.offlineMaps, backgroundScope)
        assertFalse(model.state.value.canSendDraft)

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
        val model = MapViewModel(env.catalog)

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
        val model = MapViewModel(env.catalog)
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

        // Следующий сдвиг без сети о том же сбое не напоминает.
        model.onMove(GeoPoint(54.9, 20.5), 13.0, MapArea(20.4, 54.8, 20.6, 55.0))
        advanceTimeBy(MapViewModel.MOVE_DEBOUNCE_MS + 50)
        runCurrent()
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
        val model = CatalogViewModel(env.catalog, env.trips)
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
        val model = CatalogViewModel(env.catalog, env.trips)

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
        val model = CatalogViewModel(env.catalog, env.trips)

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
        val model = CatalogViewModel(env.catalog, env.trips)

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
        val model = PlaceEditViewModel(null, env.catalog)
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
        val model = PlaceEditViewModel("p-1", env.catalog)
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
        val model = UsersViewModel(env.admin, env.session)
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

    // --- Подбор маршрута ---

    @Test
    fun generatedPlanBecomesTrip() = runTest(dispatcher) {
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /categories") -> ok to categories
                call.startsWith("GET /cities") -> ok to cities
                call.startsWith("POST /recommendations/plan") -> ok to """{"profile":"foot","days":[{"day_index":0,
                    "stops":[{"place":${place("p-1", "Музей янтаря")},"start_time":"10:00:00","duration_min":90,
                    "travel_distance_m":500.0,"travel_duration_s":400.0}],"distance_m":1000.0,"duration_min":120}]}"""
                else -> null
            }
        }.apply { signIn() }
        val model = PlanViewModel(env.catalog, env.trips, env.auth.currentInterests, startDate = LocalDate(2027, 5, 1))
        val ready = model.await { it.options.value != null }
        assertEquals("Калининград", ready.city?.name)
        assertFalse(ready.canSave)

        model.generate()
        val planned = model.await { it.plan != null }
        // Название поездки предлагается по городу; сохранить можно, раз в плане есть места.
        assertEquals("Калининград", planned.title)
        assertTrue(planned.canSave)

        model.save()
        val tripId = model.await { it.createdTripId != null }.createdTripId!!
        assertEquals(listOf("Музей янтаря"), env.trips.observeItems(tripId).first().map { it.place?.name })
    }

    private val museum = com.tripplanner.model.Place(
        id = "place-1", name = "Музей янтаря", category = "museum", lat = 54.7220, lon = 20.5226,
        visitDurationMin = 90, popularity = 0.9,
    )
    private val gate = museum.copy(id = "place-2", name = "Королевские ворота", lat = 54.7141, lon = 20.5336)
}
