package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.res.Res
import com.tripplanner.res.error_no_connection
import com.tripplanner.ui.CatalogCities
import com.tripplanner.ui.CatalogState
import com.tripplanner.ui.CatalogViewModel
import com.tripplanner.ui.MapViewModel
import com.tripplanner.ui.base.uiText
import com.tripplanner.ui.today
import com.tripplanner.ui.userCities
import io.ktor.http.HttpStatusCode
import io.ktor.http.parseQueryString
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** Каталог, ограниченный городом поездки, и отбор по интересам пользователя. */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogCityTest : ScreenModelTest() {
    private class Spot(val id: String, val category: String, val lat: Double, val lon: Double)

    private val tower = Spot("Эйфелева башня", "sight", 48.8584, 2.2945)
    private val louvre = Spot("Лувр", "museum", 48.8606, 2.3376)
    private val temple = Spot("Сэнсо-дзи", "religion", 35.7148, 139.7967)
    private val museum = Spot("Токийский музей", "museum", 35.7188, 139.7765)
    private val spots = listOf(tower, louvre, temple, museum)

    private val paris = TripDestination(1, "Париж", lat = 48.8566, lon = 2.3522, radiusKm = 15.0, days = 2)
    private val tokyo = TripDestination(2, "Токио", lat = 35.6895, lon = 139.6917, radiusKm = 25.0, days = 2)

    private val ok = HttpStatusCode.OK

    private fun page(found: List<Spot>) = ok to found.joinToString(",", """{"items":[""", """],"total":${found.size}}""") {
        // Город у места — район: искать по нему нельзя.
        """{"id":"${it.id}","name":"${it.id}","category":"${it.category}","lat":${it.lat},"lon":${it.lon},
            "city":"Район","visit_duration_min":60,"popularity":0.5,"images":[],"is_published":true}"""
    }

    /** Отвечает, как сервер: понимает круг, категории и текст. */
    private fun search(call: String): Pair<HttpStatusCode, String> {
        val query = parseQueryString(call.substringAfter('?'))
        val categories = query["categories"]?.split(",")
        return page(
            spots.filter { spot ->
                val radius = query["radius_m"]?.toDouble()
                val inCircle = radius == null || run {
                    val lat = query["lat"]!!.toDouble()
                    val dy = spot.lat - lat
                    val dx = (spot.lon - query["lon"]!!.toDouble()) * cos(lat * PI / 180)
                    hypot(dx, dy) * 111_320 <= radius
                }
                inCircle && (categories == null || spot.category in categories) &&
                    query["q"].orEmpty().let { spot.id.contains(it, ignoreCase = true) }
            },
        )
    }

    private fun area(status: String, radiusKm: Double = 25.0) =
        ok to """{"id":"area","radius_km":$radiusKm,"status":"$status","stage":"places","places_count":2,"hotels_count":0}"""

    private fun env(places: suspend (String) -> Pair<HttpStatusCode, String>? = ::search) = Env { call, _ ->
        when {
            call.startsWith("GET /places") -> places(call)
            "/areas" in call -> area("ready")
            else -> null
        }
    }

    private suspend fun Env.trip(vararg cities: TripDestination, start: LocalDate = LocalDate(2027, 5, 1), days: Int = 4) =
        trips.createTrip("Поездка", null, start, start.plus(days - 1, DateTimeUnit.DAY), cities.toList(), emptyList())

    private fun Env.picker(tripId: String, day: Int) =
        CatalogViewModel(catalog, trips, areas = areas, scope = CatalogCities.OfTrip(tripId, day)).tracked()

    private fun Env.tab() = CatalogViewModel(catalog, trips, areas = areas, scope = CatalogCities.OfUser).tracked()

    private fun Env.placeCalls() = calls.map { it.first }.filter { it.startsWith("GET /places") }

    private val CatalogState.names get() = places.items.map { it.name }

    private fun CatalogState.loaded(city: String?) = this.city?.name == city && !places.loading

    // --- Место для дня поездки ---

    @Test
    fun pickerShowsOnlyPlacesOfTheCityOfTheDay() = runTest(dispatcher) {
        val env = env()
        val model = env.picker(env.trip(tokyo, paris), day = 0)

        val first = model.await { it.loaded("Токио") }
        assertEquals(listOf("Сэнсо-дзи", "Токийский музей"), first.names)
        // Общая выдача с Эйфелевой башней не запрашивалась ни разу, а город передан кругом.
        val query = parseQueryString(env.placeCalls().single().substringAfter('?'))
        assertEquals(listOf("35.6895", "139.6917", "25000.0"), listOf(query["lat"], query["lon"], query["radius_m"]))
        assertNull(query["city"])
        assertEquals(listOf("Токио", "Париж"), first.cities.map { it.name })

        // Поиск остаётся внутри города.
        model.onQueryChange("башня")
        advanceTimeBy(500)
        val found = model.await { it.query == "башня" && !it.places.loading }
        assertTrue(found.names.isEmpty())
        assertTrue("radius_m=" in env.placeCalls().last())
    }

    @Test
    fun pickerStartsWithTheCityOfItsOwnDayAndSwitches() = runTest(dispatcher) {
        val env = env()
        val model = env.picker(env.trip(tokyo, paris), day = 2)
        assertEquals(listOf("Эйфелева башня", "Лувр"), model.await { it.loaded("Париж") }.names)

        model.selectCity(model.state.value.cities.first())

        runCurrent()
        assertEquals(listOf("Сэнсо-дзи", "Токийский музей"), model.await { it.loaded("Токио") }.names)
    }

    @Test
    fun tripWithoutCitiesKeepsTheWholeCatalog() = runTest(dispatcher) {
        val env = env()
        val model = env.picker(env.trip(), day = 0)

        assertEquals(4, model.await { !it.places.loading }.places.items.size)
        assertFalse("radius_m" in env.placeCalls().single())
        assertTrue(env.calls.none { "/areas" in it.first })
    }

    @Test
    fun lateAnswerForThePreviousCityIsNotShown() = runTest(dispatcher) {
        val asked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val env = env { call ->
            if ("lat=35" in call) {
                asked.complete(Unit)
                release.await()
            }
            search(call)
        }
        val model = env.picker(env.trip(tokyo, paris), day = 0)
        asked.await()

        model.selectCity(model.state.value.cities.last())

        runCurrent()
        val shown = model.await { it.loaded("Париж") }
        release.complete(Unit)
        // Поздний ответ идёт через настоящие фоновые потоки: даём ему дойти до модели.
        withContext(Dispatchers.Default) { delay(500) }
        runCurrent()

        assertEquals(listOf("Эйфелева башня", "Лувр"), shown.names)
        assertEquals(shown.names, model.state.value.names)
    }

    @Test
    fun listRefreshesWhenPlacesOfTheCityAreCollected() = runTest(dispatcher) {
        // Часы теста идут быстрее фоновых потоков: без остановки опрос успел бы закончиться до первой выдачи.
        val collected = CompletableDeferred<Unit>()
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /places") -> if (collected.isCompleted) search(call) else page(emptyList())
                call.startsWith("POST /areas") -> area("loading")
                call.startsWith("GET /areas") -> {
                    collected.await()
                    area("ready")
                }
                else -> null
            }
        }
        val model = env.picker(env.trip(tokyo), day = 0)

        val waiting = model.await { it.collecting && !it.places.loading }
        assertTrue(waiting.places.items.isEmpty())
        collected.complete(Unit)
        val ready = model.await { it.places.items.isNotEmpty() }
        assertEquals(listOf("Сэнсо-дзи", "Токийский музей"), ready.names)
        assertFalse(ready.collecting)
    }

    @Test
    fun circleWidenedByTheServerIsUsed() = runTest(dispatcher) {
        // Поездку сохранили раньше, чем сервер выяснил, что рядом с центром мест нет.
        val env = env()
        val model = env.picker(env.trip(tokyo.copy(radiusKm = 1.0)), day = 0)

        assertEquals(2, model.await { it.places.items.isNotEmpty() }.places.items.size)
        assertTrue("radius_m=25000.0" in env.placeCalls().last())
    }

    @Test
    fun offlineShowsSavedPlacesOfThisCityOnly() = runTest(dispatcher) {
        var online = true
        val env = Env { call, _ ->
            when {
                !online -> null
                call.startsWith("GET /places") -> search(call)
                "/areas" in call -> area("ready")
                else -> null
            }
        }
        val rome = TripDestination(3, "Рим", lat = 41.9, lon = 12.5, radiusKm = 20.0, days = 1)
        val tripId = env.trip(tokyo, paris, rome)
        val before = env.picker(tripId, day = 0)
        before.await { it.loaded("Токио") && it.area?.ready == true }
        before.selectCity(before.state.value.cities[1])
        runCurrent()
        before.await { it.loaded("Париж") && it.area?.ready == true }

        online = false
        val model = env.picker(tripId, day = 0)
        val saved = model.await { it.loaded("Токио") }
        assertTrue(saved.savedOnly)
        assertEquals(setOf("Сэнсо-дзи", "Токийский музей"), saved.names.toSet())
        // Поиск и категории работают и по сохранённому.
        model.toggleCategory("museum")
        runCurrent()
        assertEquals(listOf("Токийский музей"), model.await { it.selected.isNotEmpty() && !it.places.loading }.names)
        model.clearCategories()
        runCurrent()

        // О Риме на устройстве ничего нет: чужие места его не заменяют.
        model.selectCity(model.state.value.cities.last())
        runCurrent()
        val empty = model.await { it.loaded("Рим") }
        assertEquals(uiText(Res.string.error_no_connection), empty.places.error)
        assertFalse(empty.savedOnly)

        // Связь вернулась — список обновляется сам.
        model.selectCity(model.state.value.cities.first())
        runCurrent()
        model.await { it.loaded("Токио") && it.savedOnly && it.area?.offline == true }
        online = true
        assertEquals(2, model.await { !it.places.loading && !it.savedOnly }.places.items.size)
    }

    // --- Вкладка каталога ---

    @Test
    fun tabOpensWithTheCityOfTheNearestTripAndKeepsTheChoice() = runTest(dispatcher) {
        val env = env()
        env.trip(paris, start = today().plus(40, DateTimeUnit.DAY))
        env.trip(tokyo, start = today().plus(5, DateTimeUnit.DAY))
        val model = env.tab()

        val opened = model.await { it.loaded("Токио") }
        assertEquals(listOf("Токио", "Париж"), opened.cities.map { it.name })
        assertFalse("Эйфелева башня" in opened.names)

        model.selectCity(null)

        runCurrent()
        assertEquals(4, model.await { it.loaded(null) }.places.items.size)

        // Новая поездка раньше прежних, но «Все» выбрал пользователь.
        env.trip(paris.copy(destinationId = 7, name = "Версаль"), start = today().plus(1, DateTimeUnit.DAY))
        assertNull(model.await { it.cities.size == 3 }.city)
    }

    @Test
    fun tabWithoutTripsShowsTheWholeCatalog() = runTest(dispatcher) {
        val env = env()
        val model = env.tab()
        val state = model.await { !it.places.loading }
        assertEquals(4, state.places.items.size)
        assertTrue(state.cities.isEmpty())
    }

    @Test
    fun ongoingTripGivesTheCityOfTodayAndArchivedTripsGiveNone() {
        val today = LocalDate(2027, 5, 3)
        fun trip(id: String, start: LocalDate, end: LocalDate, vararg cities: TripDestination) =
            Trip(id, id, startDate = start, endDate = end, updatedAt = "", destinations = cities.toList())
        val past = trip("past", LocalDate(2027, 4, 1), LocalDate(2027, 4, 4), paris)
        val now = trip("now", LocalDate(2027, 5, 1), LocalDate(2027, 5, 4), paris, tokyo)

        assertEquals("Токио", userCities(listOf(past, now), today).default?.name)
        assertEquals(listOf("Париж", "Токио"), userCities(listOf(past, now), today).cities.map { it.name })
        for (archived in listOf(past, now.copy(archived = true))) {
            val options = userCities(listOf(archived), today)
            assertNull(options.default)
            assertTrue(options.cities.isEmpty())
        }
        // Последний день поездка ещё действует.
        assertEquals("Токио", userCities(listOf(now), LocalDate(2027, 5, 4)).default?.name)
    }

    // --- Интересы ---

    @Test
    fun interestsNarrowTheCatalogAndCategoriesAddToThem() = runTest(dispatcher) {
        val env = env()
        val model = CatalogViewModel(env.catalog, env.trips, interests = env.auth.interests).tracked()
        assertTrue(model.await { !it.places.loading }.interests.isEmpty())

        // Интересы есть и у гостя.
        env.auth.updateInterests(listOf("museum"))
        model.await { it.interests == setOf("museum") }
        val before = env.placeCalls().size
        model.toggleInterests()
        runCurrent()
        assertEquals(setOf("Лувр", "Токийский музей"), model.await { it.places.items.size == 2 }.names.toSet())

        model.toggleCategory("religion")

        runCurrent()
        assertEquals(setOf("Лувр", "Токийский музей", "Сэнсо-дзи"), model.await { it.places.items.size == 3 }.names.toSet())
        assertEquals(before + 2, env.placeCalls().size)

        // Сброс категорий отметку не снимает.
        model.clearCategories()
        runCurrent()
        assertEquals(2, model.await { !it.places.loading && it.selected.isEmpty() }.places.items.size)

        // Интересы поменяли в профиле — выдача следует за ними, а без интересов не отбирается.
        env.auth.updateInterests(listOf("sight"))
        runCurrent()
        assertEquals(listOf("Эйфелева башня"), model.await { it.places.items.size == 1 }.names)
        env.auth.updateInterests(emptyList())
        runCurrent()
        assertFalse(model.await { it.places.items.size == 4 }.hasFilters)
    }

    @Test
    fun interestsNarrowTheMap() = runTest(dispatcher) {
        val env = Env { call, _ ->
            when {
                call.startsWith("GET /cities") -> ok to "[]"
                call.startsWith("GET /places") -> search(call)
                else -> null
            }
        }
        env.auth.updateInterests(listOf("museum"))
        val model = MapViewModel(env.catalog, env.auth.interests).tracked()
        model.await { it.camera.value != null && it.interests.isNotEmpty() }
        model.onMove(GeoPoint(0.0, 0.0), 1.0, MapArea(-180.0, -85.0, 180.0, 85.0))
        advanceTimeBy(MapViewModel.MOVE_DEBOUNCE_MS + 50)
        model.await { it.places.size == 4 }

        model.toggleInterests()

        runCurrent()
        assertEquals(setOf("Лувр", "Токийский музей"), model.await { it.places.size == 2 }.places.map { it.name }.toSet())
        model.toggleInterests()
        runCurrent()
        model.await { it.places.size == 4 }
    }
}
