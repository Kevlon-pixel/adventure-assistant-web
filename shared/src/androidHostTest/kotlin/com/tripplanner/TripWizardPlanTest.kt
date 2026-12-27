package com.tripplanner

import androidx.lifecycle.SavedStateHandle
import com.tripplanner.model.AppJson
import com.tripplanner.model.AreaStatus
import com.tripplanner.model.Destination
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Pace
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.TripPlanRequest
import com.tripplanner.res.Res
import com.tripplanner.res.area_error_limit
import com.tripplanner.res.error_too_many_attempts
import com.tripplanner.res.plan_error_busy
import com.tripplanner.res.travel_by_car
import com.tripplanner.res.travel_by_foot
import com.tripplanner.ui.AreaWatcher
import com.tripplanner.ui.AutoFillProblem
import com.tripplanner.ui.DayLoad
import com.tripplanner.ui.NextScreen
import com.tripplanner.ui.StartMode
import com.tripplanner.ui.TripFill
import com.tripplanner.ui.TripWizardViewModel
import com.tripplanner.ui.WhereStage
import com.tripplanner.ui.WizardStep
import com.tripplanner.ui.base.uiText
import com.tripplanner.ui.byWhat
import com.tripplanner.ui.suggestedTitle
import io.ktor.http.HttpStatusCode
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

private val OK = HttpStatusCode.OK
private const val CATEGORIES = """[
    {"id":1,"slug":"museum","name":"Музеи","default_visit_min":90,"group":"culture"},
    {"id":2,"slug":"beach","name":"Пляжи","default_visit_min":60,"group":"nature"}]"""

/** Мастер после выбора дат: загрузка мест, точка старта, план и сохранение. */
@OptIn(ExperimentalCoroutinesApi::class)
class TripWizardPlanTest : ScreenModelTest() {
    private fun area(id: String, status: String, extra: String = "", radius: Double = 5.0) =
        """{"id":"$id","destination_id":1,"name":"x","lat":1.0,"lon":1.0,"radius_km":$radius,"status":"$status",
            "stage":null,"places_count":3,"hotels_count":2,"updated_at":null$extra}"""

    private fun stop(id: String, time: String) =
        """{"place":{"id":"$id","name":"Место $id","category":"museum","lat":1.0,"lon":1.0,"visit_duration_min":60,
            "popularity":0.5},"start_time":"$time","duration_min":60,"travel_distance_m":500.0,"travel_duration_s":400.0}"""

    private fun day(index: Int, city: Int, vararg stops: String) =
        """{"day_index":$index,"destination_index":$city,"stops":[${stops.joinToString()}],"distance_m":2000.0,
            "duration_min":300,"return_leg":${if (stops.isEmpty()) "null" else """{"distance_m":700.0,"duration_s":600.0}"""},
            "approximate":true}"""

    private fun plan(vararg days: String, uncovered: String = "") =
        """{"profile":"foot","days":[${days.joinToString()}],"uncovered_interests":[$uncovered]}"""

    /** Сервер, у которого всё готово; [special] отвечает раньше и может вернуть null — тогда обычный ответ. */
    private fun env(special: suspend (call: String, body: String) -> Pair<HttpStatusCode, String>? = { _, _ -> null }) =
        Env { call, body ->
            special(call, body) ?: when {
                call == "POST /areas" -> OK to area("area-${Regex("destination_id\":(\\d+)").find(body)?.groupValues?.get(1)}", "ready")
                call.startsWith("GET /areas/") && "/hotels" in call -> OK to """{"items":[{"id":"h-1","name":"Маяк","kind":"hotel",
                    "lat":2.0,"lon":3.0,"address":null,"stars":3}],"total":1}"""
                call == "GET /categories" -> OK to CATEGORIES
                call == "POST /recommendations/trip-plan" -> OK to plan(day(0, 0, stop("a", "10:00:00"), stop("b", "12:00:00")))
                else -> null
            }
        }

    private fun Env.wizard(interests: List<String> = emptyList(), saved: SavedStateHandle = SavedStateHandle()) =
        TripWizardViewModel(destinations, areas, catalog, trips, interests, saved) { LocalDate(2027, 1, 1) }.tracked()

    private fun city(id: Int, name: String) =
        Destination(id, name, "Область", "RU", "Россия", lat = 50.0 + id, lon = 20.0, population = null, radiusKm = 5.0)

    /** Проходит «куда» и «когда»: по одному дню на город, если [days] не задано. */
    private fun TripWizardViewModel.toStart(vararg names: String, days: Int = names.size) {
        names.forEachIndexed { index, name ->
            pick(city(index + 1, name))
            addPicked()
        }
        next()
        // Пока не решено иначе, шаги считаются по полному пути.
        assertEquals(WizardStep.entries.toList(), state.value.steps)
        setDates(LocalDate(2027, 5, 1), LocalDate.fromEpochDays(LocalDate(2027, 5, 1).toEpochDays() + days - 1))
        next()
        if (names.size > 1) next()
        assertEquals(WizardStep.Start, state.value.step)
    }

    /** Отвечает на «Откуда начинаем?» об очередном городе: «Пока не знаю», если точка ещё не выбрана. */
    private fun TripWizardViewModel.pickStartIfNone() {
        if (state.value.asked!!.key !in state.value.starts) startUndecided()
        next()
    }

    private suspend fun TripWizardViewModel.toPlan() {
        repeat(state.value.cities.size) { pickStartIfNone() }
        // Пришедшие позже категории просят план ещё раз, и отказ, которого ждёт тест, мог бы промелькнуть.
        await { it.categories.value != null }
        chooseFill(TripFill.Auto)
        repeat(3) { next() }
        assertEquals(WizardStep.Plan, state.value.step)
    }

    private fun Env.count(call: String) = calls.count { it.first == call }

    // --- Подпись главной кнопки ---

    @Test
    fun buttonNamesScreenItOpens() = runTest(dispatcher) {
        val model = env().wizard()
        fun screen() = model.state.value.nextScreen
        for (id in 1..2) {
            model.pick(city(id, "Город $id"))
            model.addPicked()
        }
        assertEquals(NextScreen.Step(WizardStep.When), screen())
        model.next()
        model.setDates(LocalDate(2027, 5, 1), LocalDate(2027, 5, 2))
        assertEquals(NextScreen.CityDays, screen())
        model.next()
        assertFalse(model.state.value.showsCalendar)
        assertEquals(NextScreen.Step(WizardStep.Start), screen())
        model.next()
        assertEquals(NextScreen.CityStart(city(2, "Город 2")), screen())
        model.startUndecided()
        model.next()
        assertEquals("Город 2", model.state.value.asked?.name)
        assertEquals(NextScreen.Step(WizardStep.Fill), screen())
        model.startUndecided()
        model.next()
        // Путь зависит от ответа, поэтому без него кнопка ничего не обещает.
        assertNull(screen())
        model.chooseFill(TripFill.Manual)
        assertEquals(NextScreen.Step(WizardStep.Name), screen())
        model.chooseFill(TripFill.Auto)
        for (step in listOf(WizardStep.Interests, WizardStep.Travel, WizardStep.Plan, WizardStep.Name)) {
            assertEquals(NextScreen.Step(step), screen())
            if (step == WizardStep.Name) model.await { it.plan != null }
            model.next()
            assertEquals(step, model.state.value.step)
        }
        assertEquals(NextScreen.Save, screen())
    }

    @Test
    fun oneCityGoesFromDatesStraightToStart() = runTest(dispatcher) {
        val model = env().wizard()
        model.pick(city(1, "Рим"))
        model.addPicked()
        model.next()
        model.setDates(LocalDate(2027, 5, 1), null)
        assertEquals(NextScreen.Step(WizardStep.Start), model.state.value.nextScreen)
        model.next()
        assertEquals(NextScreen.Step(WizardStep.Fill), model.state.value.nextScreen)
    }

    // --- Загрузка мест ---

    @Test
    fun placesAreLoadedWhileUserAnswersAndPollingEndsWithReadyCity() = runTest(dispatcher) {
        val asked = AtomicInteger()
        val env = env { call, _ ->
            when (call) {
                "POST /areas" -> HttpStatusCode.Accepted to area("a", "pending")
                "GET /areas/a" -> OK to area("a", if (asked.incrementAndGet() < 3) "loading" else "ready", radius = 10.0)
                else -> null
            }
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.await { it.areasReady }
        advanceTimeBy(60_000)

        assertEquals(3, asked.get())
        assertEquals(1, env.count("POST /areas"))
        assertEquals("""{"destination_id":1}""", env.bodies("POST /areas").single())
        // Круг, который сервер расширил, поездка получает расширенным.
        assertEquals(10.0, model.state.value.destinations().single().radiusKm)
    }

    @Test
    fun pollingRespectsServerDelayAndStopsOffScreen() = runTest(dispatcher) {
        val env = env { call, _ ->
            val waiting = OK to area("a", "pending", ""","retry_after_s":120,"error":"timeout"""")
            if (call == "POST /areas" || call == "GET /areas/a") waiting else null
        }
        suspend fun polls(count: Int) = withContext(Dispatchers.Default) {
            withTimeout(5_000) { while (env.count("GET /areas/a") < count) delay(5) }
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.await { it.areas.values.any { load -> load.area != null } }

        advanceTimeBy(119_000)
        assertEquals(0, env.count("GET /areas/a"))
        advanceTimeBy(2_000)
        // Первый опрос уже ушёл, срок следующего наступает в фоне. Экран скрыт до ожидания ответа:
        // пока тест ждёт настоящий поток, виртуальное время идёт само.
        model.setVisible(false)
        polls(1)
        repeat(5) {
            advanceTimeBy(200_000)
            withContext(Dispatchers.Default) { delay(50) }
        }
        assertEquals(1, env.count("GET /areas/a"))

        assertTrue(model.state.value.areas.values.single().running)
        model.setVisible(true)
        testScheduler.runCurrent()
        polls(2)
    }

    @Test
    fun lostConnectionIsShownAndRecoversItself() = runTest(dispatcher) {
        var online = false
        val env = Env { call, _ -> if (online && call == "POST /areas") OK to area("a", "ready") else null }
        val model = env.wizard()
        model.toStart("Рим")
        assertEquals(AutoFillProblem.Offline, model.await { it.areas.values.any { load -> load.offline } }.autoFillProblem)

        online = true
        advanceTimeBy(AreaWatcher.RETRY_S * 1000L + 1)
        assertNull(model.await { it.areasReady }.autoFillProblem)
    }

    @Test
    fun failedLoadingIsRepeatedOnlyByUser() = runTest(dispatcher) {
        var works = false
        val env = env { call, _ ->
            if (call == "POST /areas" && !works) OK to area("a", "failed", ""","error":"source_unavailable"""") else null
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.await { it.areas.values.any { load -> load.area != null } }
        advanceTimeBy(600_000)
        assertEquals(1, env.count("POST /areas"))

        works = true
        model.retryAreas()
        model.await { it.areasReady }
    }

    // --- Откуда ---

    @Test
    fun everyCityHasItsOwnStart() = runTest(dispatcher) {
        val env = env()
        val model = env.wizard()
        model.toStart("Рим", "Осло", "Лима")
        model.await { it.areasReady }

        model.pickHotel()
        val hotel = model.await { it.hotels.items.isNotEmpty() }.hotels.items.single()
        model.startFrom(hotel)
        assertEquals(StartMode.Options, model.state.value.startMode)
        model.next()

        model.pickPoint()
        // Метка стоит над центром города, пока карту не сдвинули.
        assertEquals(GeoPoint(52.0, 20.0), model.state.value.startPoint)
        model.movePoint(GeoPoint(10.0, 200.0))
        model.nameStartPoint("  Вокзал ")
        model.startFromPoint()
        model.next()
        // Третий город: ничего не выбрано заранее, и дальше без ответа не пройти.
        assertFalse(model.state.value.canGoOn)
        model.next()
        assertEquals(WizardStep.Start, model.state.value.step)
        model.startUndecided()
        model.next()
        assertEquals(WizardStep.Fill, model.state.value.step)

        val starts = model.state.value.destinations().map { it.start }
        assertEquals(listOf("hotel", "point", null), starts.map { it?.kind })
        assertEquals("h-1", starts[0]?.hotelId)
        assertEquals("Вокзал", starts[1]?.name)
        assertEquals(-160.0, starts[1]!!.lon)

        // Назад — к последнему городу; «Пока не знаю» отменяет выбранную точку, а точка — его.
        model.back()
        assertEquals("Лима", model.state.value.asked?.name)
        model.back()
        model.startUndecided()
        assertNull(model.state.value.destinations()[1].start)
        assertTrue(model.state.value.canGoOn)
        model.pickPoint()
        model.startFromPoint()
        assertTrue(model.state.value.undecided.none { it == model.state.value.asked!!.key })
    }

    @Test
    fun undecidedStartLetsThroughWithoutHotelsAndSurvivesProcessDeath() = runTest(dispatcher) {
        val env = env { call, _ -> if (call == "POST /areas") OK to area("a", "failed") else null }
        val saved = SavedStateHandle()
        val model = env.wizard(saved = saved)
        model.toStart("Рим")
        model.await { it.areas.values.any { load -> !load.running } }
        assertFalse(model.state.value.canGoOn)
        model.startUndecided()
        testScheduler.runCurrent()

        val copy = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to saved.get<String>(TripWizardViewModel.SAVED_KEY)))
        val restored = env.wizard(saved = copy)
        assertTrue(restored.state.value.canGoOn)
        restored.next()
        assertEquals(WizardStep.Fill, restored.state.value.step)
        // Адреса центра города никто не спрашивал.
        assertTrue(env.addressCalls().isEmpty())
    }

    @Test
    fun hotelsBecomeAvailableByThemselvesAfterReturnToApp() = runTest(dispatcher) {
        var ready = false
        val env = env { call, _ ->
            if (call == "POST /areas" || call == "GET /areas/a") OK to area("a", if (ready) "ready" else "loading") else null
        }
        val model = env.wizard()
        model.toStart("Рим")
        assertTrue(model.await { it.areas.values.any { load -> load.area != null } }.areas.values.single().running)
        model.setVisible(false)
        ready = true
        model.setVisible(true)

        val area = model.await { it.areasReady }.areas.values.single().area
        assertEquals(2, area?.hotelsCount)
        model.pickHotel()
        model.await { it.hotels.items.isNotEmpty() }
        // Поиск по названию уходит на сервер.
        val before = model.state.value.hotels.attempt
        model.searchHotels("маяк")
        model.await { it.hotels.attempt > before && it.hotels.items.isNotEmpty() }
        assertTrue(env.calls.any { "/hotels?q=" in it.first })
    }

    // --- Адрес точки ---

    /** Ответ на запрос адреса; прочее — как обычно. */
    private fun addressEnv(answer: suspend (call: String) -> Pair<HttpStatusCode, String>?) =
        env { call, _ -> if (call.startsWith("GET /destinations/address")) answer(call) else null }

    private fun address(text: String?) =
        OK to """{"address":${text?.let { "\"$it\"" }},"attribution":"© OpenStreetMap contributors"}"""

    private fun Env.addressCalls() = calls.map { it.first }.filter { it.startsWith("GET /destinations/address") }

    @Test
    fun addressIsRequestedOnceMapStops() = runTest(dispatcher) {
        val env = addressEnv { address("улица Ленина, 12") }
        val model = env.wizard()
        model.toStart("Рим")
        model.pickPoint()
        repeat(5) {
            model.movePoint(GeoPoint(51.0, 20.1 + it / 100.0))
            advanceTimeBy(500)
        }
        assertTrue(env.addressCalls().isEmpty())
        model.await { it.startPointAddress != null }
        assertEquals(listOf("GET /destinations/address?lat=51.0&lon=20.14"), env.addressCalls())

        // Карта дрогнула: точка и адрес прежние.
        model.movePoint(GeoPoint(51.000001, 20.140001))
        assertEquals("улица Ленина, 12", model.state.value.startPointAddress?.address)
        model.startFromPoint()
        assertEquals("© OpenStreetMap contributors", model.state.value.let { it.addressSource(it.cities[0]) })
    }

    @Test
    fun lateAddressIsNotGivenToAnotherPoint() = runTest(dispatcher) {
        val first = CompletableDeferred<Unit>()
        val env = addressEnv { call ->
            if ("20.1" in call) {
                // Ответ приходит, хотя запрос уже отменён.
                withContext(NonCancellable) { first.await() }
                address("Старая, 1")
            } else {
                address(if ("20.2" in call) "Новая, 2" else null)
            }
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.pickPoint()
        model.movePoint(GeoPoint(51.0, 20.1))
        advanceTimeBy(701)
        model.movePoint(GeoPoint(51.0, 20.2))
        assertNull(model.state.value.startPointAddress)
        model.await { it.startPointAddress?.address == "Новая, 2" }
        first.complete(Unit)
        withContext(Dispatchers.Default) { delay(100) }
        testScheduler.runCurrent()
        assertEquals("Новая, 2", model.state.value.startPointAddress?.address)
        assertFalse(GeoPoint(51.0, 20.1) in model.state.value.addresses)
    }

    @Test
    fun addressIsSavedWithPointAndOwnNameWins() = runTest(dispatcher) {
        val env = addressEnv { address("улица Ленина, 12") }
        val saved = SavedStateHandle()
        val model = env.wizard(saved = saved)
        model.toStart("Рим", "Осло")
        model.pickPoint()
        model.movePoint(GeoPoint(10.0, 200.0))
        // Точку выбрали и ушли к следующему городу, не дождавшись адреса.
        model.startFromPoint()
        testScheduler.runCurrent()
        model.next()
        model.pickPoint()
        model.nameStartPoint("Дом")
        model.startFromPoint()
        model.await { it.startName(it.cities[0]) != null && it.addresses.size > 1 }
        assertEquals(listOf("улица Ленина, 12", "Дом"), model.state.value.destinations().map { it.start?.name })

        // Адрес — не подпись: при возврате на карту поле остаётся пустым.
        model.back()
        model.pickPoint()
        assertEquals("", model.state.value.startPointName)
        testScheduler.runCurrent()

        // После выгрузки адрес на месте и без сети.
        val copy = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to saved.get<String>(TripWizardViewModel.SAVED_KEY)))
        val restored = Env { _, _ -> null }.wizard(saved = copy)
        assertEquals(listOf("улица Ленина, 12", "Дом"), restored.state.value.destinations().map { it.start?.name })
    }

    @Test
    fun pointIsChosenWithoutAddress() = runTest(dispatcher) {
        // Адреса нет, сети нет, сервер прежней версии принимает «address» за номер города.
        val answers = listOf(address(null), null, HttpStatusCode.UnprocessableEntity to """{"detail":"invalid"}""")
        for (answer in answers) {
            val env = addressEnv { answer }
            val model = env.wizard()
            model.toStart("Рим")
            model.pickPoint()
            model.movePoint(GeoPoint(10.0, 20.0))
            advanceTimeBy(5_000)
            withContext(Dispatchers.Default) { withTimeout(5_000) { while (env.addressCalls().none { "lat=10.0" in it }) delay(5) } }
            testScheduler.runCurrent()
            model.startFromPoint()
            val start = assertNotNull(model.state.value.destinations().single().start)
            assertEquals(GeoPoint(10.0, 20.0) to null, start.point to start.name)
            assertTrue(model.state.value.canGoOn)
            // О той же точке источник больше не спрашивают.
            advanceTimeBy(100_000)
            withContext(Dispatchers.Default) { delay(50) }
            assertEquals(1, env.addressCalls().count { "lat=10.0" in it })
        }
    }

    @Test
    fun slowAddressDoesNotHoldWizardAndIsShownWhenItComes() = runTest(dispatcher) {
        // Сервер отвечает об адресе до 6,5 секунды.
        val answered = CompletableDeferred<Unit>()
        val env = addressEnv {
            answered.await()
            address("улица Ленина, 12")
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.pickPoint()
        advanceTimeBy(TripWizardViewModel.ADDRESS_DELAY_MS + 1)
        withContext(Dispatchers.Default) { withTimeout(10_000) { while (env.addressCalls().isEmpty()) delay(5) } }
        model.startFromPoint()
        assertTrue(model.state.value.canGoOn)
        model.next()
        assertEquals(WizardStep.Fill, model.state.value.step)
        advanceTimeBy(6_500)
        assertNull(model.state.value.startName(model.state.value.cities[0]))

        answered.complete(Unit)
        model.await { it.startName(it.cities[0]) == "улица Ленина, 12" }
        assertEquals("улица Ленина, 12", model.state.value.destinations().single().start?.name)
        assertEquals(1, env.addressCalls().size)
    }

    @Test
    fun busyServerIsAskedForAddressOnceMoreForSamePoint() = runTest(dispatcher) {
        // Срок, ушёл ли пользователь с шага, сколько запросов ждать.
        for ((retryAfter, left, expected) in listOf(Triple(2, false, 2), Triple(2, true, 1), Triple(3600, false, 1))) {
            val asked = CompletableDeferred<Unit>()
            val answer = CompletableDeferred<Unit>()
            val env = addressEnv {
                asked.complete(Unit)
                answer.await()
                HttpStatusCode.ServiceUnavailable to """{"detail":"busy"}"""
            }
            env.retryAfterS = retryAfter
            val model = env.wizard()
            model.toStart("Рим")
            model.pickPoint()
            testScheduler.runCurrent()
            advanceTimeBy(701)
            // Уходят, когда запрос уже у сервера: ушедший раньше его бы просто отменил.
            asked.await()
            if (left) model.back()
            answer.complete(Unit)
            // Ответ приходит из настоящего потока: сколько его ждать, заранее не известно.
            withContext(Dispatchers.Default) {
                withTimeout(10_000) {
                    while (env.addressCalls().size < expected) {
                        delay(5)
                        withContext(dispatcher) { advanceTimeBy(1_000) }
                    }
                }
            }
            // Больше запросов не будет, сколько ни жди.
            repeat(10) {
                withContext(Dispatchers.Default) { delay(10) }
                advanceTimeBy(500_000)
            }
            assertEquals(expected, env.addressCalls().size, "$retryAfter, $left")
        }
    }

    @Test
    fun suggestedTitleListsCitiesWithoutDates() {
        val cities = listOf("Токио", "Киото", "Хиросима", "Осака", "Нара", "Кобе", "Нагоя")
        assertEquals("Токио", suggestedTitle(cities.take(1)))
        assertEquals("Токио и Киото", suggestedTitle(cities.take(2)))
        assertEquals("Токио, Киото и Хиросима", suggestedTitle(cities.take(3)))
        assertEquals("Токио, Киото и ещё 2 города", suggestedTitle(cities.take(4)))
        assertEquals("Токио, Киото и ещё 5 городов", suggestedTitle(cities))
        assertEquals("", suggestedTitle(emptyList()))
        // Название длиннее 200 символов сервер не примет.
        assertEquals(200, suggestedTitle(listOf("я".repeat(150), "ю".repeat(150))).length)
    }

    // --- Чем наполнить ---

    @Test
    fun manualTripSkipsPlanAndIsSavedEmpty() = runTest(dispatcher) {
        val env = env()
        val model = env.wizard()
        model.toStart("Рим", "Осло")
        repeat(2) { model.pickStartIfNone() }
        assertFalse(model.state.value.canGoOn)
        assertEquals(8, model.state.value.steps.size)
        model.chooseFill(TripFill.Manual)
        assertEquals(5, model.state.value.steps.size)
        model.next()

        val state = model.state.value
        assertEquals(WizardStep.Name, state.step)
        assertEquals("Рим и Осло", state.title)
        // Название длиннее 200 символов сервер не примет: лишнее в поле не попадает.
        model.setTitle("я".repeat(201))
        assertEquals(200, model.state.value.title.length)
        model.setTitle(" ")
        assertFalse(model.state.value.canGoOn)
        model.setTitle("Отпуск")
        model.next()

        val id = model.await { it.createdTripId != null }.createdTripId!!
        val trip = env.trips.observeTrip(id).first()!!
        assertEquals("Отпуск", trip.title)
        assertEquals(LocalDate(2027, 5, 2), trip.endDate)
        assertEquals(listOf("Рим" to 1, "Осло" to 1), trip.destinations!!.map { it.name to it.days })
        assertEquals(1L, trip.destinations!!.first().destinationId)
        assertTrue(env.trips.observeItems(id).first().isEmpty())
        assertEquals(0, env.count("POST /recommendations/trip-plan"))
        // О способе передвижения не спрашивали.
        assertNull(trip.travelProfile)
    }

    @Test
    fun profileChosenBeforeSwitchingToManualIsSaved() = runTest(dispatcher) {
        val env = env()
        val model = env.wizard()
        model.toStart("Рим")
        model.pickStartIfNone()
        model.chooseFill(TripFill.Auto)
        model.next()
        model.next()
        assertEquals(WizardStep.Travel, model.state.value.step)
        model.setProfile(TravelProfile.Car)
        model.back()
        model.back()
        model.chooseFill(TripFill.Manual)
        model.next()
        assertEquals(WizardStep.Name, model.state.value.step)
        model.next()

        val id = model.await { it.createdTripId != null }.createdTripId!!
        assertEquals(TravelProfile.Car, env.store.trip(id)?.travelProfile)
    }

    @Test
    fun longTripCannotBeFilledAutomatically() = runTest(dispatcher) {
        val model = env().wizard()
        model.toStart("Рим", days = 31)
        assertEquals(AutoFillProblem.TooLong, model.state.value.autoFillProblem)
        model.pickStartIfNone()
        model.chooseFill(TripFill.Auto)
        assertFalse(model.state.value.canGoOn)

        model.setDates(LocalDate(2027, 5, 1), LocalDate(2027, 5, 30))
        assertNull(model.state.value.autoFillProblem)
    }

    // --- План ---

    @Test
    fun planIsBuiltFromAnswersAndSavedWithoutRemovedPlaces() = runTest(dispatcher) {
        val env = env { call, _ ->
            if (call != "POST /recommendations/trip-plan") return@env null
            OK to plan(
                day(0, 0, stop("a", "10:00:00"), stop("b", "12:00:00"), stop("c", "14:00:00")),
                day(1, 1, stop("d", "10:15:00")),
                uncovered = """{"destination_index":1,"interests":["beach"]}""",
            )
        }
        val model = env.wizard(interests = listOf("museum", "gone"))
        model.toStart("Рим", "Осло")
        model.pickPoint()
        model.startFromPoint()
        repeat(2) { model.pickStartIfNone() }
        model.chooseFill(TripFill.Auto)
        model.next()
        model.await { it.categories.value != null }
        // Отмечено то, что выбрано в профиле.
        model.toggleInterest("beach")
        model.next()
        model.setProfile(TravelProfile.Car)
        model.setPace(Pace.Relaxed)
        model.next()
        model.await { it.plan != null }

        val request = AppJson.decodeFromString<TripPlanRequest>(env.bodies("POST /recommendations/trip-plan").single())
        // Категории, которой больше нет в каталоге, в запросе нет.
        assertEquals(listOf("beach", "museum"), request.interests)
        assertEquals(TravelProfile.Car to Pace.Relaxed, request.profile to request.pace)
        assertEquals(listOf("area-1" to 1, "area-2" to 1), request.destinations.map { it.areaId to it.days })

        model.removeStop(0, "b")
        val first = model.state.value.plannedDays.first()
        assertEquals(listOf("a", "c"), first.stops.map { it.stop.place.id })
        // Дорогу к месту после убранного и итог дня сервер не считал: показывать нечего.
        assertNotNull(first.stops[0].travel)
        assertNull(first.stops[1].travel)
        assertNull(first.distanceM)
        assertNotNull(first.returnLeg)

        model.next()
        model.next()
        val id = model.await { it.createdTripId != null }.createdTripId!!
        assertEquals(TravelProfile.Car, env.store.trip(id)?.travelProfile)
        val items = env.trips.observeItems(id).first()
        assertEquals(listOf("Место a", "Место c", "Место d"), items.map { it.title })
        assertEquals(listOf(0, 0, 1), items.map { it.item.dayIndex })
        assertEquals(LocalTime(10, 15), items.last().item.startTime)
    }

    @Test
    fun planIsKeptUntilAnswersChange() = runTest(dispatcher) {
        val env = env()
        val model = env.wizard()
        model.toStart("Рим")
        model.toPlan()
        model.await { it.plan != null }
        model.removeStop(0, "a")

        model.back()
        model.next()
        testScheduler.runCurrent()
        assertEquals(1, env.count("POST /recommendations/trip-plan"))
        assertEquals(1, model.state.value.plannedDays.single().stops.size)

        model.back()
        model.setPace(Pace.Intense)
        model.next()
        model.await { it.plan != null }
        assertEquals(2, env.count("POST /recommendations/trip-plan"))
        assertEquals(2, model.state.value.plannedDays.single().stops.size)
    }

    @Test
    fun hotelIsViewedOnMapWithoutLosingList() = runTest(dispatcher) {
        val env = env { call, _ ->
            if ("/hotels" !in call) return@env null
            fun hotel(id: Int) = """{"id":"h-$id","name":"Маяк $id","kind":"hotel","lat":2.0,"lon":$id.0,"address":null,"stars":3}"""
            OK to """{"items":[${hotel(1)},${hotel(2)}],"total":2}"""
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.await { it.areasReady }
        model.pickHotel()
        model.await { it.hotels.items.isNotEmpty() }
        val before = model.state.value.hotels.attempt
        model.searchHotels("маяк")
        val (first, second) = model.await { it.hotels.attempt > before && it.hotels.items.isNotEmpty() }.hotels.items

        model.viewHotel(first)
        // Нажатие на соседнюю метку.
        model.viewHotel(second)
        assertEquals(second, model.state.value.viewedHotel)
        val asked = env.calls.count { "/hotels" in it.first }
        model.back()
        val list = model.state.value
        assertNull(list.viewedHotel)
        assertEquals(StartMode.Hotel to "маяк", list.startMode to list.hotelQuery)
        assertEquals(listOf(first, second), list.hotels.items)
        assertEquals(asked, env.calls.count { "/hotels" in it.first })

        model.viewHotel(second)
        model.startFrom(second)
        assertEquals("h-2", model.state.value.chosenHotel?.hotelId)
        assertEquals(StartMode.Options to null, model.state.value.let { it.startMode to it.viewedHotel })

        // Выбранный открывается на карте и без списка; «Назад» возвращает к вопросу.
        model.viewChosenHotel()
        val viewed = model.state.value.viewedHotel!!
        assertEquals(listOf<Any?>("h-2", "Маяк 2", 2.0, 2.0, null), viewed.run { listOf(id, name, lat, lon, address) })
        model.back()
        assertEquals(StartMode.Options to null, model.state.value.let { it.startMode to it.viewedHotel })
        assertEquals("h-2", model.state.value.chosenHotel?.hotelId)
    }

    /** План одного дня с тремя местами по часу: дорога до первого и обратно известна. */
    private fun threeStopsEnv() = env { call, _ ->
        if (call != "POST /recommendations/trip-plan") return@env null
        OK to plan(day(0, 0, stop("a", "10:00:00"), stop("b", "12:00:00"), stop("c", "14:30:00")), day(1, 0, stop("d", "10:00:00")))
    }

    private fun TripWizardViewModel.times() = state.value.plannedDays.first().stops.map { it.startTime?.toString() to it.durationMin }

    @Test
    fun changedDurationShiftsRestOfTheDayAndIsSaved() = runTest(dispatcher) {
        val env = threeStopsEnv()
        val model = env.wizard()
        model.toStart("Рим", days = 2)
        model.toPlan()
        model.await { it.plan != null }

        model.setDuration(0, "a", 90)
        assertEquals(listOf("10:00" to 90, "12:30" to 60, "15:00" to 60), model.times())
        model.setDuration(0, "b", 15)
        assertEquals(listOf("10:00" to 90, "12:30" to 15, "14:15" to 60), model.times())
        val days = model.state.value.plannedDays
        // Сервер насчитал 300 минут: +30 и −45. Дорога прежняя, другой день не изменился.
        assertEquals(285 to 2000.0, days[0].durationMin to days[0].distanceM)
        assertEquals(LocalTime(10, 0) to 300, days[1].stops.single().startTime to days[1].durationMin)

        // Убранное место больше ничего не сдвигает.
        model.removeStop(0, "a")
        assertEquals(listOf("12:00" to 15, "13:45" to 60), model.times())
        // За полночь время начала не переносится: в этом дне его нет.
        model.setDuration(0, "b", 12 * 60)
        assertEquals(listOf("12:00" to 720, null to 60), model.times())
        model.setDuration(0, "b", 15)

        model.next()
        model.next()
        val id = model.await { it.createdTripId != null }.createdTripId!!
        val items = env.trips.observeItems(id).first().map { it.item }
        assertEquals(listOf(15, 60, 60), items.map { it.durationMin })
        assertEquals(LocalTime(13, 45), items[1].startTime)
    }

    @Test
    fun changedDurationSurvivesProcessDeathButNotAnotherPlan() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val env = threeStopsEnv()
        val model = env.wizard(saved = saved)
        model.toStart("Рим", days = 2)
        model.toPlan()
        model.await { it.plan != null }
        model.setDuration(0, "a", 90)
        testScheduler.runCurrent()

        val copy = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to saved.get<String>(TripWizardViewModel.SAVED_KEY)))
        val restored = env.wizard(saved = copy)
        restored.await { it.plan != null }
        assertEquals(90, restored.times().first().second)

        restored.back()
        restored.setPace(Pace.Intense)
        restored.next()
        restored.await { it.plan != null }
        assertEquals(60, restored.times().first().second)
        // И с прежними ответами план уже другой: изменённое время не возвращается.
        restored.back()
        restored.setPace(Pace.Normal)
        restored.next()
        restored.await { it.plan != null }
        assertEquals(60, restored.times().first().second)
    }

    @Test
    fun dayWithoutStartHasNoWayToFirstPlaceAndBack() = runTest(dispatcher) {
        val model = threeStopsEnv().wizard()
        model.toStart("Рим", days = 2)
        model.toPlan()
        val day = model.await { it.plan != null }.plannedDays.first()
        assertEquals(listOf(false, true, true), day.stops.map { it.travel != null })
        assertNull(day.returnLeg)
        assertNotNull(day.distanceM)
    }

    @Test
    fun wayBackEndsTheDayAndMovesWithIt() = runTest(dispatcher) {
        val model = threeStopsEnv().wizard()
        model.toStart("Рим", days = 2)
        model.pickPoint()
        model.nameStartPoint("Вокзал")
        model.startFromPoint()
        model.toPlan()
        model.await { it.plan != null }
        fun day() = model.state.value.plannedDays.first()

        // Последнее место с 14:30, час там и 10 минут обратно.
        assertEquals(600.0, day().returnLeg?.durationS)
        assertEquals(LocalTime(15, 40), day().returnTime)
        model.setDuration(0, "a", 90)
        assertEquals(LocalTime(16, 10) to 330, day().returnTime to day().durationMin)
        // Без среднего места время то же, а без последнего дорога обратно неизвестна.
        model.removeStop(0, "b")
        assertEquals(LocalTime(16, 10), day().returnTime)
        model.removeStop(0, "c")
        assertNull(day().returnLeg)
        assertNull(day().returnTime)
    }

    @Test
    fun overloadedDayIsReportedButNotForbidden() = runTest(dispatcher) {
        val model = threeStopsEnv().wizard()
        model.toStart("Рим", days = 2)
        model.pickPoint()
        model.startFromPoint()
        model.toPlan()
        model.await { it.plan != null }
        fun day() = model.state.value.plannedDays.first()

        assertEquals(DayLoad.Normal, day().load)
        // Сервер насчитал 300 минут; 12 часов — ещё не много.
        model.setDuration(0, "a", 60 + 420)
        assertEquals(720 to DayLoad.Normal, day().durationMin to day().load)
        model.setDuration(0, "a", 60 + 425)
        assertEquals(DayLoad.Long, day().load)
        // Возвращались в 15:40: до полуночи остаётся 500 минут.
        model.setDuration(0, "a", 60 + 499)
        assertEquals(LocalTime(23, 59) to DayLoad.Long, day().returnTime to day().load)
        model.setDuration(0, "a", 60 + 501)
        assertEquals(null to DayLoad.Overflow, day().returnTime to day().load)
        assertEquals(DayLoad.Normal, model.state.value.plannedDays[1].load)
        assertTrue(model.state.value.canGoOn)
    }

    @Test
    fun overloadIsReportedByWhatIsKnownAfterRemoval() = runTest(dispatcher) {
        val model = threeStopsEnv().wizard()
        model.toStart("Рим", days = 2)
        model.pickPoint()
        model.startFromPoint()
        model.toPlan()
        model.await { it.plan != null }
        fun day() = model.state.value.plannedDays.first()

        // Два посещения по 12 часов, третье место убрано: дорога до него и обратно неизвестна.
        model.setDuration(0, "a", 720)
        model.setDuration(0, "b", 720)
        assertEquals(DayLoad.Overflow, day().load)
        model.removeStop(0, "c")
        assertNull(day().durationMin)
        // 1440 минут и два отрезка по 400 секунд.
        assertEquals(1453 to DayLoad.Overflow, day().knownMin to day().load)

        // Меньше 12 часов известной части — предупреждать не о чем.
        model.setDuration(0, "a", 60)
        model.setDuration(0, "b", 646)
        assertEquals(719 to DayLoad.Normal, day().knownMin to day().load)
        model.setDuration(0, "b", 648)
        assertEquals(DayLoad.Long, day().load)

        // Осталось одно место с 12:00: дорога до него тоже неизвестна, до полуночи ровно 12 часов.
        model.removeStop(0, "a")
        model.setDuration(0, "b", 720)
        assertEquals(720 to DayLoad.Normal, day().knownMin to day().load)
        model.setDuration(0, "b", 721)
        assertEquals(DayLoad.Overflow, day().load)

        model.removeStop(0, "b")
        assertEquals(0 to DayLoad.Normal, day().knownMin to day().load)
    }

    @Test
    fun gapOfRemovedPlaceCountsTowardsMidnight() = runTest(dispatcher) {
        val model = threeStopsEnv().wizard()
        model.toStart("Рим", days = 2)
        model.toPlan()
        model.await { it.plan != null }
        fun day() = model.state.value.plannedDays.first()

        // Места в 10:00 и 14:30, между ними убранное: известно 11 часов, но день кончается в 00:30.
        model.removeStop(0, "b")
        model.setDuration(0, "c", 600)
        assertEquals(660 to DayLoad.Overflow, day().knownMin to day().load)
        // Ровно в полночь — ещё тот же день.
        model.setDuration(0, "c", 570)
        assertEquals(DayLoad.Normal, day().load)
    }

    @Test
    fun wayIsNamedNextToDistance() {
        assertEquals(Res.string.travel_by_foot, TravelProfile.Foot.byWhat)
        assertEquals(Res.string.travel_by_car, TravelProfile.Car.byWhat)
    }

    @Test
    fun placesLostByServerAreLoadedAgain() = runTest(dispatcher) {
        val asked = AtomicInteger()
        val env = env { call, _ ->
            if (call == "POST /recommendations/trip-plan" && asked.incrementAndGet() == 1) {
                HttpStatusCode.Conflict to """{"detail":"area_not_ready","area_ids":["area-1"]}"""
            } else {
                null
            }
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.toPlan()

        assertNull(model.await { it.plan != null }.planError)
        assertEquals(2, env.count("POST /areas"))
    }

    @Test
    fun repeatedRefusalEndsWithErrorNotWithEndlessLoading() = runTest(dispatcher) {
        val env = env { call, _ ->
            if (call == "POST /recommendations/trip-plan") HttpStatusCode.NotFound to """{"detail":"Area not found"}""" else null
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.toPlan()
        model.await { it.planError != null }
        assertEquals(2, env.count("POST /recommendations/trip-plan"))
    }

    @Test
    fun busyServerIsExplainedAndPlanRepeated() = runTest(dispatcher) {
        val asked = AtomicInteger()
        val env = env { call, _ ->
            if (call == "POST /recommendations/trip-plan" && asked.incrementAndGet() == 1) {
                HttpStatusCode.ServiceUnavailable to """{"detail":"Too many trips are being planned, try again later"}"""
            } else {
                null
            }
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.toPlan()
        assertEquals(uiText(Res.string.plan_error_busy), model.await { it.planError != null }.planError)

        model.retryPlan()
        assertNull(model.await { it.plan != null }.planError)
    }

    @Test
    fun emptyTripCanBeSavedWithoutWaitingForPlaces() = runTest(dispatcher) {
        val env = env { call, _ ->
            if (call == "POST /areas" || call.startsWith("GET /areas/")) OK to area("a", "loading") else null
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.toPlan()
        assertFalse(model.state.value.canGoOn)
        model.saveWithoutPlan()
        assertEquals(WizardStep.Name, model.state.value.step)
        // Передумал — можно вернуться и дождаться.
        model.back()
        assertEquals(WizardStep.Plan, model.state.value.step)
        model.saveWithoutPlan()
        model.next()

        val id = model.await { it.createdTripId != null }.createdTripId!!
        assertTrue(env.trips.observeItems(id).first().isEmpty())
        // Шаг со способом пройден: предложенный «Пешком» пользователь оставил сам.
        assertEquals(TravelProfile.Foot, env.store.trip(id)?.travelProfile)
    }

    // --- План действителен только для своего запроса ---

    /** Готовый план одного города, к которому добавлен второй; его места сервер отдаёт по [second]. */
    private suspend fun TripWizardViewModel.addSecondCityAfterPlan() {
        toStart("Суздаль", days = 2)
        toPlan()
        await { it.plan != null }
        while (state.value.step != WizardStep.Where) back()
        pick(city(2, "Плёс"))
        addPicked()
        next()
        setDates(LocalDate(2027, 5, 1), LocalDate(2027, 5, 3))
        next()
        if (state.value.step == WizardStep.When) next()
        toPlan()
    }

    private fun assertOldPlanIsGone(model: TripWizardViewModel) {
        assertNull(model.state.value.plan)
        assertTrue(model.state.value.plannedDays.isEmpty())
        assertFalse(model.state.value.canGoOn)
        model.next()
        assertEquals(WizardStep.Plan, model.state.value.step)
    }

    @Test
    fun planOfOtherCitiesIsNotShownWhileNewCityIsLoading() = runTest(dispatcher) {
        var ready = false
        val env = env { call, body ->
            when {
                call == "POST /areas" && "\"destination_id\":2" in body -> OK to area("area-2", "loading")
                call == "GET /areas/area-2" -> OK to area("area-2", if (ready) "ready" else "loading")
                else -> null
            }
        }
        val model = env.wizard()
        model.addSecondCityAfterPlan()
        model.await { it.areas["2"]?.area?.status == AreaStatus.Loading }
        assertOldPlanIsGone(model)

        ready = true
        advanceTimeBy(AreaWatcher.POLL_S * 1000L + 1)
        model.await { it.plan != null }
        val request = AppJson.decodeFromString<TripPlanRequest>(env.bodies("POST /recommendations/trip-plan").last())
        assertEquals(listOf("area-1", "area-2"), request.destinations.map { it.areaId })
    }

    @Test
    fun planOfOtherCitiesIsNotShownWhenNewCityFails() = runTest(dispatcher) {
        for (refusal in listOf(OK to area("area-2", "failed"), HttpStatusCode.TooManyRequests to """{"detail":"x"}""")) {
            val env = env { call, body -> if (call == "POST /areas" && "\"destination_id\":2" in body) refusal else null }
            val model = env.wizard()
            model.addSecondCityAfterPlan()
            model.await { it.areas.values.any { load -> !load.ready && !load.running } }
            assertOldPlanIsGone(model)
        }
    }

    @Test
    fun latePlanForOldAnswersIsIgnored() = runTest(dispatcher) {
        val late = CompletableDeferred<Unit>()
        val env = env { call, body ->
            if (call == "POST /recommendations/trip-plan" && "\"pace\":\"normal\"" in body) {
                withContext(NonCancellable) { late.await() }
                OK to plan(day(0, 0, stop("old", "10:00:00")))
            } else {
                null
            }
        }
        val model = env.wizard()
        model.toStart("Рим")
        model.toPlan()
        model.back()
        model.setPace(Pace.Intense)
        model.next()
        model.await { it.plan != null }
        late.complete(Unit)
        withContext(Dispatchers.Default) { delay(50) }
        testScheduler.runCurrent()

        assertEquals(listOf("a", "b"), model.state.value.plannedDays.single().stops.map { it.stop.place.id })
    }

    @Test
    fun tripIsNotSavedWithPlanThatNoLongerFits() = runTest(dispatcher) {
        val env = env()
        val model = env.wizard()
        model.toStart("Рим")
        model.toPlan()
        model.await { it.plan != null }
        model.next()
        assertEquals(WizardStep.Name, model.state.value.step)
        model.setPace(Pace.Intense)
        model.next()

        assertEquals(WizardStep.Plan, model.state.value.step)
        assertTrue(env.trips.observeTrips().first().isEmpty())
        model.await { it.plan != null }
        assertEquals(2, env.count("POST /recommendations/trip-plan"))
    }

    @Test
    fun chosenStartIsSentWithPlanRequest() = runTest(dispatcher) {
        val env = env()
        val model = env.wizard()
        model.toStart("Рим", "Осло")
        model.pickPoint()
        model.movePoint(GeoPoint(10.0, 200.0))
        model.startFromPoint()
        model.toPlan()
        model.await { it.plan != null }

        val request = AppJson.decodeFromString<TripPlanRequest>(env.bodies("POST /recommendations/trip-plan").single())
        assertEquals(listOf(GeoPoint(10.0, -160.0), null), request.destinations.map { it.start })
    }

    @Test
    fun repeatedTapDoesNotSaveTripTwice() = runTest(dispatcher) {
        val env = env()
        val model = env.wizard()
        model.toStart("Рим")
        model.pickStartIfNone()
        model.chooseFill(TripFill.Manual)
        model.next()
        assertTrue(model.state.value.canGoOn)
        model.next()
        assertFalse(model.state.value.canGoOn)
        model.next()

        model.await { it.createdTripId != null }
        testScheduler.advanceUntilIdle()
        withContext(Dispatchers.Default) { delay(50) }
        testScheduler.advanceUntilIdle()
        assertEquals(1, env.trips.observeTrips().first().size)
    }

    @Test
    fun carIsSuggestedOnlyWhenPlacesAreOutOfWalkingReach() = runTest(dispatcher) {
        val env = env { call, _ ->
            if (call == "POST /recommendations/trip-plan") OK to plan(day(0, 0, stop("a", "10:00:00")), day(1, 0)) else null
        }
        val model = env.wizard()
        model.toStart("Рим", days = 2)
        model.toPlan()
        val state = model.await { it.plan != null }
        // У города три места, в плане одно.
        assertEquals(listOf(false, true), listOf(0, 1).map(state::carMayHelp))
        model.removeStop(0, "a")
        // Первый день опустошил сам пользователь.
        assertFalse(model.state.value.carMayHelp(0))

        model.back()
        model.setProfile(TravelProfile.Car)
        model.next()
        assertFalse(model.await { it.plan != null }.carMayHelp(1))
    }

    @Test
    fun requestLimitIsNotCalledCityLimit() = runTest(dispatcher) {
        val texts = mapOf(
            "Too many attempts, try again in a minute" to Res.string.error_too_many_attempts,
            "Too many new cities requested, try again later" to Res.string.area_error_limit,
        )
        for ((detail, text) in texts) {
            val env = env { call, _ -> if (call == "POST /areas") HttpStatusCode.TooManyRequests to """{"detail":"$detail"}""" else null }
            val model = env.wizard()
            model.toStart("Рим")
            val state = model.await { it.areas.values.any { load -> load.error != null } }
            assertEquals(uiText(text), state.areas.values.single().error)
        }
    }

    // --- Выгрузка приложения ---

    @Test
    fun removedPlaceReturnsInAnotherPlanWithAndWithoutProcessDeath() = runTest(dispatcher) {
        for (unloaded in listOf(false, true)) {
            val saved = SavedStateHandle()
            val env = env()
            var model = env.wizard(interests = listOf("museum", "gone"), saved = saved)
            model.toStart("Рим")
            model.toPlan()
            model.await { it.plan != null && it.categories.value != null }
            model.removeStop(0, "a")
            model.back()
            if (unloaded) {
                testScheduler.runCurrent()
                val copy = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to saved.get<String>(TripWizardViewModel.SAVED_KEY)))
                model = env.wizard(saved = copy)
                model.await { it.areasReady }
            }
            model.setPace(Pace.Intense)
            model.next()
            val state = model.await { it.plan != null }
            assertEquals(listOf("a", "b"), state.plannedDays.single().stops.map { it.stop.place.id }, "выгрузка: $unloaded")
        }
    }

    // --- Важные места ---

    private val highlight = """{"destination_index":0,"place":{"id":"h","name":"Собор","category":"museum","lat":1.0,"lon":1.0,
        "visit_duration_min":60,"popularity":0.9}}"""

    private fun richPlan(day: String, highlights: String = "", unplaced: String = "") =
        """{"profile":"foot","days":[$day],"uncovered_interests":[],"highlights":[$highlights],"unplaced_place_ids":[$unplaced]}"""

    /** Сервер с важным местом «h»: в плане оно появляется по просьбе, если [fits]. */
    private fun highlightEnv(fits: () -> Boolean = { true }) = env { call, body ->
        when {
            call != "POST /recommendations/trip-plan" -> null
            """"include_place_ids":["h"]""" !in body ->
                OK to richPlan(day(0, 0, stop("a", "10:00:00"), stop("b", "12:00:00")), highlight)
            fits() -> OK to richPlan(day(0, 0, stop("h", "10:00:00"), stop("a", "11:00:00"), stop("b", "12:00:00")))
            else -> OK to richPlan(day(0, 0, stop("a", "10:00:00")), highlight, unplaced = "\"h\"")
        }
    }

    private fun TripWizardViewModel.stops() = state.value.plannedDays.flatMap { it.stops }.map { it.stop.place.id }

    @Test
    fun highlightIsAddedAndCancelled() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val env = highlightEnv()
        val model = env.wizard(saved = saved)
        model.toStart("Рим")
        model.toPlan()
        val place = model.await { it.plan != null }.highlights(0).single()
        model.removeStop(0, "a")

        model.include(0, place)
        // Пока план пересчитывается, действует прежний.
        assertTrue(model.state.value.change!!.running)
        assertEquals(listOf("b"), model.stops())
        model.await { it.change == null }
        // Место, которое пользователь убрал сам, с новым планом не вернулось.
        assertEquals(listOf("h", "b"), model.stops())
        assertTrue(model.state.value.highlights(0).isEmpty())

        // После выгрузки план запрашивается с тем же местом.
        testScheduler.runCurrent()
        val copy = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to saved.get<String>(TripWizardViewModel.SAVED_KEY)))
        val restored = env.wizard(saved = copy)
        restored.await { it.plan != null }
        assertEquals(listOf("h", "b"), restored.stops())

        model.removeStop(0, "h")
        model.await { it.change == null }
        assertEquals(listOf("b"), model.stops())
        assertEquals(listOf("h"), model.state.value.highlights(0).map { it.id })
        assertTrue(model.state.value.planRequest()!!.includePlaceIds.isEmpty())
    }

    @Test
    fun planStaysWhenHighlightDoesNotFitOrFails() = runTest(dispatcher) {
        var online = true
        val env = highlightEnv(fits = { if (online) false else error("offline") })
        val model = env.wizard()
        model.toStart("Рим")
        model.toPlan()
        val place = model.await { it.plan != null }.highlights(0).single()

        model.include(0, place)
        // Место есть и среди важных, и среди непоместившихся: сказано, почему его нет, но снова оно не предлагается.
        assertEquals(setOf("h"), model.await { it.change == null }.suggestion?.refused)
        assertEquals(listOf("a", "b"), model.stops())
        assertTrue(model.state.value.planRequest()!!.includePlaceIds.isEmpty())

        online = false
        model.include(0, place)
        model.await { it.change?.running == false }
        assertEquals(listOf("a", "b"), model.stops())
        assertEquals(listOf("h"), model.state.value.highlights(0).map { it.id })
        assertTrue(model.state.value.canGoOn)
        // Ушли с шага: сообщение относилось к нему.
        model.next()
        assertNull(model.state.value.change)
    }

    @Test
    fun addedHighlightOfRemovedCityIsNotRequested() = runTest(dispatcher) {
        val model = highlightEnv().wizard()
        model.toStart("Рим")
        model.toPlan()
        model.include(0, model.await { it.plan != null }.highlights(0).single())
        model.await { it.change == null }
        assertEquals(listOf("h"), model.state.value.planRequest()!!.includePlaceIds)
        while (model.state.value.step != WizardStep.Where) model.back()
        model.removeCity(city(1, "Рим").key)
        model.pick(city(2, "Осло"))
        model.addPicked()
        model.next()
        model.await { it.areasReady }
        assertTrue(model.state.value.planRequest()!!.includePlaceIds.isEmpty())
    }

    @Test
    fun choiceSavedByPreviousVersionIsRestored() = runTest(dispatcher) {
        // Так мастер записывал выбор, пока не помнил, из какого плана убраны места.
        val old = """{"step":"Name","cities":[{"id":1,"name":"Рим","region":"Область","country_code":"RU","country":"Россия",
            "lat":51.0,"lon":20.0,"population":null,"radius_km":5.0}],"map_center":{"lat":51.0,"lon":20.0},"map_zoom":8.0,
            "start":"2027-05-01","end":null,"dates_confirmed":true,"picking_dates":false,"own_days":{},"start_city":0,
            "starts":{},"fill":"Auto","interests":[],"profile":"foot","profile_chosen":true,"pace":"normal",
            "removed":["0/a"],"without_plan":false,"own_title":"Отпуск"}"""
        val model = env().wizard(saved = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to old)))
        assertEquals("Отпуск", model.state.value.title)
        // Своего названия не вводили — оно предлагается по городам.
        val unnamed = old.replace("\"Отпуск\"", "null")
        val suggested = env().wizard(saved = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to unnamed)))
        assertEquals("Рим", suggested.state.value.title)
        // О стране та версия не спрашивала: города уже выбраны, поиск — по всему миру.
        assertEquals(WhereStage.Map to null, model.state.value.whereStage to model.state.value.country)
        assertEquals(WizardStep.Plan, model.state.value.step)
        model.await { it.plan != null }

        // Запись, которую не разобрать, — это новый мастер, а не падение.
        val broken = env().wizard(saved = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to """{"step":"Gone"}""")))
        assertEquals(WizardStep.Where, broken.state.value.step)
        assertEquals(WhereStage.Country, broken.state.value.whereStage)
    }

    @Test
    fun choiceSurvivesProcessDeath() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val env = env()
        val model = env.wizard(interests = listOf("museum"), saved = saved)
        model.toStart("Рим")
        model.pickPoint()
        model.nameStartPoint("Дом")
        model.startFromPoint()
        model.setProfile(TravelProfile.Car)
        model.toPlan()
        model.await { it.plan != null }
        model.removeStop(0, "a")
        model.next()
        model.setTitle("Отпуск")
        testScheduler.runCurrent()

        val copy = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to saved.get<String>(TripWizardViewModel.SAVED_KEY)))
        val restored = env.wizard(saved = copy)
        // План не хранится: мастер возвращается к нему и подбирает заново, а не сохраняет поездку пустой.
        assertEquals(WizardStep.Plan, restored.state.value.step)
        val state = restored.await { it.plan != null }
        assertEquals(listOf("b"), state.plannedDays.single().stops.map { it.stop.place.id })
        assertEquals(TravelProfile.Car to true, state.profile to state.profileChosen)
        assertEquals("Отпуск", state.title)
        assertEquals("Дом", state.destinations().single().start?.name)
        assertEquals(setOf("museum"), state.interests)
    }
}
