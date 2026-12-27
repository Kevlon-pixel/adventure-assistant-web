package com.tripplanner

import androidx.lifecycle.SavedStateHandle
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.DestinationRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.data.createHttpClient
import com.tripplanner.model.Destination
import com.tripplanner.model.GeoPoint
import com.tripplanner.res.Res
import com.tripplanner.res.country_unavailable
import com.tripplanner.res.error_no_connection
import com.tripplanner.ui.canPick
import com.tripplanner.ui.AutoFillProblem
import com.tripplanner.ui.CityPick
import com.tripplanner.ui.MapCamera
import com.tripplanner.ui.MapFocus
import com.tripplanner.ui.TripWizardState
import com.tripplanner.ui.TripWizardViewModel
import com.tripplanner.ui.WhereStage
import com.tripplanner.ui.WizardStep
import com.tripplanner.ui.base.uiText
import com.tripplanner.ui.placeLine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

private val TODAY = LocalDate(2027, 1, 1)
private const val COUNTRIES = """[{"code":"JP","name":"Япония","lat":36.0,"lon":138.0},
    {"code":"RU","name":"Россия","lat":60.0,"lon":100.0},{"code":"BL","name":"Белёвия","lat":1.0,"lon":2.0},
    {"code":"SO","name":"Южная Осония","lat":3.0,"lon":4.0}]"""

/** Мастер новой поездки: выбор страны, городов и дат с сервером-заглушкой. */
@OptIn(ExperimentalCoroutinesApi::class)
class TripWizardTest : ScreenModelTest() {
    /**
     * [server] получает путь и параметры запроса, возвращает код и JSON либо null — «нет сети».
     * Список стран отдаёт [countries], в [calls] этих запросов нет.
     */
    private inner class WizardEnv(
        countries: suspend () -> Pair<Int, String>? = { 200 to COUNTRIES },
        saved: SavedStateHandle = SavedStateHandle(),
        today: () -> LocalDate = { TODAY },
        server: suspend (path: String, params: Map<String, String>) -> Pair<Int, String>?,
    ) {
        val calls = CopyOnWriteArrayList<Map<String, String>>()
        private val engine = MockEngine { request ->
            val params = request.url.parameters.entries().associate { it.key to it.value.first() }
            val path = request.url.encodedPath.substringAfterLast('/')
            if (path != "countries") calls += params
            val (status, body) = (if (path == "countries") countries() else server(path, params))
                ?: throw IOException("offline")
            respond(
                body,
                HttpStatusCode.fromValue(status),
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        private val session = SessionStore(MapSettings()).apply { serverUrl = "http://test" }

        // Дальше выбора городов и дат эти тесты не идут: остальному слою данных сервер не отвечает.
        private val rest = Env { _, _ -> null }
        val model = TripWizardViewModel(
            DestinationRepository(Api(session, createHttpClient(engine))), rest.areas, rest.catalog, rest.trips, emptyList(),
            saved, today,
        ).tracked()
    }

    /** Ответ сервера, который задержался: [isCancelled] отпускает его и говорит, ждали ли его ещё. */
    private class SlowAnswer {
        val asked = CompletableDeferred<Unit>()
        private val release = CompletableDeferred<Unit>()
        private val cancelled = CompletableDeferred<Boolean>()

        suspend fun hold() {
            asked.complete(Unit)
            try {
                release.await()
                cancelled.complete(false)
            } catch (e: CancellationException) {
                cancelled.complete(true)
                throw e
            }
        }

        suspend fun isCancelled(): Boolean {
            release.complete(Unit)
            return cancelled.await()
        }
    }

    private fun city(id: Int?, name: String, lat: Double = 40.0, lon: Double = 40.0, country: Pair<String, String>? = null) =
        """{"id":$id,"name":"$name","region":null,"country_code":${country?.let { "\"${it.first}\"" }},
            "country":${country?.let { "\"${it.second}\"" }},
            "lat":$lat,"lon":$lon,"population":null,"radius_km":5.0}"""

    /** Мастер, в котором уже выбраны города с этими названиями. */
    private suspend fun withCities(vararg names: String): TripWizardViewModel {
        val env = WizardEnv { _, params -> 200 to "[${city(names.indexOf(params["q"]) + 1, params.getValue("q"))}]" }
        for (name in names) env.model.addFromSearch(name)
        return env.model
    }

    private suspend fun TripWizardViewModel.addFromSearch(name: String) {
        search(name)
        pick(await { it.results != null }.results!!.first())
        addPicked()
    }

    private fun TripWizardState.names() = cities.map { it.name }

    // --- Страна ---

    @Test
    fun countryIsFoundByNameOnDevice() = runTest(dispatcher) {
        val env = WizardEnv { _, _ -> null }
        assertEquals(WhereStage.Country, env.model.state.value.whereStage)
        env.model.await { it.countries.value != null }
        // По алфавиту, «ё» — рядом с «е».
        assertEquals(listOf("Белёвия", "Россия", "Южная Осония", "Япония"), env.model.state.value.foundCountries.map { it.name })

        env.model.searchCountry(" БЕЛЕ")
        assertEquals(listOf("BL"), env.model.state.value.foundCountries.map { it.code })
        // Сначала страны, которые начинаются с введённого.
        env.model.searchCountry("я")
        assertEquals(listOf("Япония", "Белёвия", "Россия", "Южная Осония"), env.model.state.value.foundCountries.map { it.name })
        env.model.searchCountry("ывап")
        assertTrue(env.model.state.value.foundCountries.isEmpty())
        assertTrue(env.calls.isEmpty())
    }

    @Test
    fun countryIsFoundByOtherNames() = runTest(dispatcher) {
        val answer = """[{"code":"RU","name":"Россия","lat":60.0,"lon":100.0,"aliases":["Russia","Российская Федерация"]},
            {"code":"BY","name":"Беларусь","lat":53.0,"lon":28.0,"aliases":["Belarus","Белоруссия","Берёзовия"]},
            {"code":"JP","name":"Япония","lat":36.0,"lon":138.0}]"""
        val env = WizardEnv(countries = { 200 to answer }) { _, _ -> null }
        env.model.await { it.countries.value != null }
        fun found(query: String): List<String> {
            env.model.searchCountry("")
            env.model.searchCountry(query)
            return env.model.state.value.foundCountries.map { it.name }
        }
        assertEquals(listOf("Россия"), found("RUSS"))
        assertEquals(listOf("Беларусь"), found("березо"))
        assertEquals(listOf("Беларусь"), found("белорус"))
        // Начало любого названия важнее середины: «Russia» раньше, чем «Belarus».
        assertEquals(listOf("Россия", "Беларусь"), found("rus"))
        // Сервер прежней версии других названий не прислал: страна ищется по своему.
        assertEquals(listOf("Япония"), found("япон"))
        assertTrue(found("japan").isEmpty())
    }

    private suspend fun TripWizardViewModel.choose(code: String) =
        chooseCountry(await { it.countries.value != null }.countries.value!!.single { it.code == code })

    @Test
    fun cityIsSearchedInsideChosenCountryUntilItIsChanged() = runTest(dispatcher) {
        val env = WizardEnv { _, params -> 200 to "[${city(1, params.getValue("q"), country = "JP" to "Япония")}]" }
        env.model.choose("JP")
        assertEquals(WhereStage.Map, env.model.state.value.whereStage)
        assertEquals(GeoPoint(36.0, 138.0), env.model.camera.center)

        env.model.addFromSearch("Киото")
        env.model.search("Осака")
        env.model.await { it.results != null }
        assertEquals(listOf<String?>("JP", "JP"), env.calls.map { it["country"] })

        // Следующий город — в другой стране, потом — без страны; выбранные города остаются.
        env.model.openCountries()
        env.model.choose("RU")
        assertEquals("", env.model.state.value.query)
        env.model.search("Тверь")
        env.model.await { it.results != null }
        env.model.openCountries()
        env.model.chooseCountry(null)
        env.model.search("Ялта")
        env.model.await { it.results != null }
        assertEquals(listOf("JP", "JP", "RU", null), env.calls.map { it["country"] })
        assertEquals(listOf("Киото"), env.model.state.value.names())
    }

    @Test
    fun tapInAnotherCountrySwitchesToIt() = runTest(dispatcher) {
        var answer = city(5, "Тверь", country = "RU" to "Россия")
        val env = WizardEnv { _, _ -> 200 to answer }
        suspend fun tap() = env.model.run {
            pick(GeoPoint(56.0, 36.0), null)
            await { it.pick is CityPick.Found }.country?.name
        }
        env.model.choose("JP")
        assertEquals("Россия", tap())
        env.model.addPicked()
        assertEquals(listOf("Тверь"), env.model.state.value.names())

        // Страны нет в списке — название берётся у самого города.
        answer = city(6, "Рим", country = "IT" to "Италия")
        assertEquals("Италия", tap())
        // У города страна не указана: ему она не приписывается, поиск идёт по всему миру.
        answer = city(7, "Симферополь")
        assertNull(tap())
        assertNull((env.model.state.value.pick as CityPick.Found).city.country)
        // По всему миру — так по всему миру: нажатие поиск не сужает.
        answer = city(5, "Тверь", country = "RU" to "Россия")
        assertNull(tap())
    }

    @Test
    fun wizardWorksWithoutCountries() = runTest(dispatcher) {
        // Нет связи; сервер прежней версии: такого адреса нет либо «countries» принят за номер города.
        for (refusal in listOf(null, 404 to """{"detail":"Not Found"}""", 422 to """{"detail":"invalid"}""")) {
            var works = false
            val env = WizardEnv(countries = { if (works) 200 to COUNTRIES else refusal }) { _, params ->
                200 to "[${city(1, params.getValue("q"))}]"
            }
            val reason = if (refusal == null) Res.string.error_no_connection else Res.string.country_unavailable
            assertEquals(uiText(reason), env.model.await { it.countries.error != null }.countries.error)
            env.model.chooseCountry(null)
            env.model.addFromSearch("Рим")
            assertNull(env.calls.single()["country"])
            assertTrue(env.model.state.value.canGoOn)

            works = true
            env.model.openCountries()
            assertEquals(4, env.model.await { it.countries.value != null }.countries.value!!.size)
            assertNull(env.model.state.value.countries.error)
        }
    }

    @Test
    fun countrySurvivesProcessDeath() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val env = WizardEnv(saved = saved) { _, _ -> null }
        env.model.choose("JP")
        testScheduler.runCurrent()

        val copy = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to saved.get<String>(TripWizardViewModel.SAVED_KEY)))
        val restored = WizardEnv(countries = { null }, saved = copy) { _, params -> 200 to "[${city(1, params.getValue("q"))}]" }
        assertEquals(WhereStage.Map to "Япония", restored.model.state.value.let { it.whereStage to it.country?.name })
        assertEquals(GeoPoint(36.0, 138.0), restored.model.camera.center)
        restored.model.search("Киото")
        restored.model.await { it.results != null }
        assertEquals("JP", restored.calls.single()["country"])
    }

    @Test
    fun backFromMapReturnsToCountriesUntilCityIsChosen() = runTest(dispatcher) {
        val env = WizardEnv { _, _ -> null }
        env.model.choose("JP")
        env.model.back()
        assertEquals(WhereStage.Country, env.model.state.value.whereStage)
        env.model.searchCountry("Рос")
        env.model.back()
        assertEquals("", env.model.state.value.countryQuery)
        env.model.back()
        assertTrue(env.model.state.value.closed)
    }

    @Test
    fun backFromMapLeadsToCountriesAndKeepsAddedCities() = runTest(dispatcher) {
        val env = WizardEnv { _, params -> 200 to "[${city(1, params.getValue("q"), country = "JP" to "Япония")}]" }
        env.model.choose("JP")
        env.model.addFromSearch("Киото")
        env.model.search("Осака")
        env.model.pick(env.model.await { it.results != null }.results!!.first())

        // Стрелка сначала закрывает предложенный город и только потом ведёт к странам — туда же, куда кнопка.
        env.model.back()
        assertEquals(WhereStage.Map to null, env.model.state.value.let { it.whereStage to it.pick })
        env.model.back()
        assertEquals(WhereStage.Country to "JP", env.model.state.value.let { it.whereStage to it.country?.code })
        assertEquals(listOf("Киото"), env.model.state.value.names())
        // Дальше назад — уже выход: города без вопроса не теряются.
        env.model.back()
        assertTrue(env.model.state.value.confirmingExit)
        env.model.stay()
        env.model.choose("RU")
        assertEquals(listOf("Киото"), env.model.state.value.names())

        // Кнопка уводит с карты сразу, вместе с недописанным поиском.
        env.model.search("Тв")
        env.model.openCountries()
        assertEquals(WhereStage.Country to "", env.model.state.value.let { it.whereStage to it.query })
    }

    @Test
    fun cancelledCountryShowsWholeWorldAgain() = runTest(dispatcher) {
        val env = WizardEnv { _, params -> 200 to "[${city(1, params.getValue("q"), country = "JP" to "Япония")}]" }
        val world = env.model.camera
        env.model.choose("JP")
        env.model.addFromSearch("Киото")
        env.model.search("Осака")
        env.model.pick(env.model.await { it.results != null }.results!!.first())
        env.model.search("Нара")
        env.model.cameraMoved(MapCamera(GeoPoint(35.0, 135.0), 9.0))

        env.model.resetCountry()

        val state = env.model.state.value
        assertEquals(WhereStage.Map, state.whereStage)
        assertNull(state.country)
        assertNull(state.pick)
        assertEquals("", state.query)
        assertEquals(listOf("Киото"), state.names())
        assertEquals(world, env.model.camera)
        // Карта на экране уже открыта: её переводят туда же и в том же масштабе.
        assertEquals(MapFocus(world.center, world.zoom), state.focus)
        env.model.search("Рим")
        env.model.await { it.results != null }
        assertNull(env.calls.last()["country"])
    }

    // --- Куда ---

    @Test
    fun searchWaitsForPauseInTyping() = runTest(dispatcher) {
        val env = WizardEnv { _, params -> 200 to "[${city(1, params.getValue("q"))}]" }

        for (text in listOf("Т", "Тб", "Тби")) {
            env.model.search(text)
            advanceTimeBy(TripWizardViewModel.SEARCH_DEBOUNCE_MS / 2)
        }

        assertEquals("Тби", env.model.await { it.results != null }.results!!.single().name)
        assertEquals(listOf("Тби"), env.calls.map { it["q"] })
    }

    @Test
    fun lateAnswerDoesNotReplaceNewerOne() = runTest(dispatcher) {
        val first = SlowAnswer()
        val env = WizardEnv { _, params ->
            if (params["q"] == "Рим") first.hold()
            200 to "[${city(1, params.getValue("q"))}]"
        }
        env.model.search("Рим")
        first.asked.await()

        env.model.search("Римини")
        env.model.await { it.results != null }

        assertTrue(first.isCancelled())
        assertEquals("Римини", env.model.state.value.results!!.single().name)
    }

    @Test
    fun newTapCancelsPreviousOne() = runTest(dispatcher) {
        val first = SlowAnswer()
        val env = WizardEnv { _, params ->
            if (params["name"] == "Рим") first.hold()
            200 to city(1, params.getValue("name"))
        }
        env.model.pick(GeoPoint(41.9, 12.5), "Рим")
        first.asked.await()

        env.model.pick(GeoPoint(59.9, 10.7), "Осло")
        env.model.await { it.pick is CityPick.Found }

        assertTrue(first.isCancelled())
        assertEquals("Осло", assertIs<CityPick.Found>(env.model.state.value.pick).city.name)
    }

    @Test
    fun unknownRegionAndCountryAreNotShown() {
        fun line(region: String?, country: String?) =
            Destination(1, "Рим", region, null, country, lat = 41.9, lon = 12.5, radiusKm = 5.0).placeLine()

        assertEquals("Лацио, Италия", line("Лацио", "Италия"))
        assertEquals("Италия", line(null, "Италия"))
        assertEquals("Лацио", line("Лацио", null))
        assertNull(line(null, null))
        // Регион, названный как сам город, ничего не добавляет.
        assertEquals("Италия", line("Рим", "Италия"))
    }

    @Test
    fun tappedLabelIsSentWithItsPoint() = runTest(dispatcher) {
        val env = WizardEnv { _, _ -> 200 to city(611717, "Тбилиси", 41.69, 44.83) }

        // За 180-м меридианом карта продолжает считать долготу дальше.
        env.model.pick(GeoPoint(41.7, 44.8 + 360), "Тбилиси")
        val pick = assertIs<CityPick.Found>(env.model.await { it.pick is CityPick.Found }.pick)

        assertEquals("Тбилиси", env.calls.single()["name"])
        assertEquals(44.8, env.calls.single().getValue("lon").toDouble(), 1e-6)
        assertNull(pick.nearestTo)
        assertEquals(GeoPoint(41.69, 44.83), env.model.state.value.focus?.point)
    }

    @Test
    fun neighbourIsNotPassedOffAsTappedPlace() = runTest(dispatcher) {
        val env = WizardEnv { _, _ -> 200 to city(1, "Цхнети") }

        env.model.pick(GeoPoint(41.7, 44.7), "Мсхалдиди")
        assertEquals("Мсхалдиди", (env.model.await { it.pick is CityPick.Found }.pick as CityPick.Found).nearestTo)

        env.model.pick(GeoPoint(41.7, 44.7), null)
        assertEquals("", (env.model.await { it.pick is CityPick.Found }.pick as CityPick.Found).nearestTo)
    }

    @Test
    fun pointWithoutCitiesIsAddedUnderOwnName() = runTest(dispatcher) {
        val env = WizardEnv { _, params ->
            params["name"]?.let { 200 to city(null, it, 10.0, -40.0) } ?: (404 to """{"detail":"Nothing nearby"}""")
        }
        env.model.pick(GeoPoint(10.0, -40.0), null)
        assertFalse(assertIs<CityPick.Unnamed>(env.model.await { it.pick is CityPick.Unnamed }.pick).canAdd)

        env.model.namePoint("Середина океана")
        env.model.addPicked()

        val state = env.model.await { it.cities.isNotEmpty() }
        assertEquals(listOf("Середина океана"), state.names())
        assertNull(state.pick)
    }

    @Test
    fun citiesAreReorderedRemovedAndNotRepeated() = runTest(dispatcher) {
        val model = withCities("Рим", "Осло", "Лима")

        model.addFromSearch("Осло")
        assertEquals(listOf("Рим", "Осло", "Лима"), model.state.value.names())

        model.moveCity(model.state.value.cities[2].key, -1)
        assertEquals(listOf("Рим", "Лима", "Осло"), model.state.value.names())
        // Дальше края города не двигаются.
        model.moveCity(model.state.value.cities[0].key, -1)
        model.moveCity(model.state.value.cities[2].key, 1)
        assertEquals(listOf("Рим", "Лима", "Осло"), model.state.value.names())

        model.removeCity(model.state.value.cities[1].key)
        assertEquals(listOf("Рим", "Осло"), model.state.value.names())
    }

    @Test
    fun withoutNetworkCityCanBeSkippedAndSearchRepeated() = runTest(dispatcher) {
        var online = false
        val env = WizardEnv { _, _ -> if (online) 200 to "[${city(1, "Рим")}]" else null }
        env.model.skipCities()
        assertEquals(WizardStep.Where, env.model.state.value.step)

        env.model.search("Рим")
        val failed = env.model.await { it.searchError != null }
        assertEquals(uiText(Res.string.error_no_connection), failed.searchError)
        assertTrue(failed.canSkipCities)

        online = true
        env.model.retrySearch()
        assertFalse(env.model.await { it.results != null }.canSkipCities)

        // Карта без связи тоже не загрузится — пропустить шаг можно и тогда.
        env.model.mapLoaded(false)
        env.model.skipCities()
        assertEquals(WizardStep.When, env.model.state.value.step)
        env.model.setDates(LocalDate(2027, 5, 1), LocalDate(2027, 5, 3))
        env.model.next()
        // Без города не о чем спрашивать «откуда» и не из чего подбирать места.
        assertEquals(WizardStep.Fill, env.model.state.value.step)
        assertEquals(AutoFillProblem.NoCity, env.model.state.value.autoFillProblem)
        assertEquals(
            listOf(WizardStep.Where, WizardStep.When, WizardStep.Fill, WizardStep.Name),
            env.model.state.value.steps,
        )
    }

    // --- Когда ---

    @Test
    fun daysAreSharedBetweenCitiesAndAdjusted() = runTest(dispatcher) {
        val model = withCities("Рим", "Осло", "Лима")
        model.next()
        model.setDates(LocalDate(2027, 4, 29), LocalDate(2027, 5, 6))
        model.next()
        assertEquals(WizardStep.When, model.state.value.step)
        assertEquals(listOf(3, 3, 2), model.state.value.stays.map { it.days })

        model.changeDays(0, more = true)
        assertEquals(listOf(4, 2, 2), model.state.value.stays.map { it.days })
        model.next()

        val state = model.state.value
        assertEquals(WizardStep.Start, state.step)
        assertEquals(
            listOf(LocalDate(2027, 4, 29), LocalDate(2027, 5, 3), LocalDate(2027, 5, 5)),
            state.stays.map { it.start },
        )
        assertEquals(state.end, state.stays.last().end)
    }

    @Test
    fun singleCityTakesWholeTripWithoutQuestions() = runTest(dispatcher) {
        val model = withCities("Рим")
        model.next()
        model.setDates(LocalDate(2027, 5, 1), null)
        model.next()

        val state = model.state.value
        assertEquals(WizardStep.Start, state.step)
        assertEquals(LocalDate(2027, 5, 1), state.lastDay)
        assertEquals(1, state.stays.single().days)
    }

    @Test
    fun unsuitableDatesDoNotLetThrough() = runTest(dispatcher) {
        val model = withCities("Рим", "Осло", "Лима")
        model.next()
        assertFalse(model.state.value.canGoOn)

        model.setDates(LocalDate(2027, 5, 1), LocalDate(2027, 5, 2))
        assertTrue(model.state.value.tooFewDays)
        model.next()
        assertTrue(model.state.value.showsCalendar)

        model.setDates(LocalDate(2027, 5, 1), LocalDate(2028, 5, 1))
        assertTrue(model.state.value.tooLong)
        assertFalse(model.state.value.canGoOn)

        // Ровно 366 дней ещё подходят.
        model.setDates(LocalDate(2027, 5, 1), LocalDate(2028, 4, 30))
        assertTrue(model.state.value.canGoOn)
    }

    @Test
    fun tripCannotStartBeforeToday() = runTest(dispatcher) {
        val model = withCities("Рим")
        model.next()
        val state = model.state.value
        assertFalse(state.canPick(LocalDate(2026, 12, 31)))
        assertTrue(state.canPick(TODAY))
        assertEquals(listOf(false, true, true), listOf(2026, 2027, 2028).map { state.canPick(LocalDate(it, 6, 1)) })

        model.setDates(LocalDate(2026, 12, 31), LocalDate(2027, 1, 3))
        assertTrue(model.state.value.startsInPast)
        assertFalse(model.state.value.canGoOn)
        model.next()
        assertEquals(WizardStep.When, model.state.value.step)
        model.setDates(TODAY, null)
        model.next()
        assertEquals(WizardStep.Start, model.state.value.step)
    }

    @Test
    fun draftWithPastDatesReturnsToCalendar() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        var today = TODAY
        val env = WizardEnv(saved = saved, today = { today }) { _, params ->
            200 to "[${city(params.getValue("q").length, params.getValue("q"))}]"
        }
        env.model.addFromSearch("Рим")
        env.model.addFromSearch("Осло")
        env.model.next()
        env.model.setDates(TODAY, LocalDate(2027, 1, 4))
        env.model.next()
        env.model.next()
        assertEquals(WizardStep.Start, env.model.state.value.step)
        testScheduler.runCurrent()

        val copy = SavedStateHandle(mapOf(TripWizardViewModel.SAVED_KEY to saved.get<String>(TripWizardViewModel.SAVED_KEY)))
        val restored = WizardEnv(saved = copy, today = { LocalDate(2027, 1, 2) }) { _, _ -> null }.model.state.value
        assertEquals(WizardStep.When, restored.step)
        assertTrue(restored.showsCalendar)
        assertFalse(restored.canGoOn)
        assertEquals(listOf("Рим", "Осло"), restored.names())

        // День сменился, пока приложение было свёрнуто.
        today = LocalDate(2027, 1, 2)
        env.model.setVisible(false)
        env.model.setVisible(true)
        assertEquals(WizardStep.When, env.model.state.value.step)
    }

    /** Подтверждённые даты заменили на [end] и, не исправив, сходили к городам и обратно. */
    private suspend fun reopenedWithEnd(end: LocalDate): TripWizardViewModel {
        val model = withCities("Рим", "Осло")
        model.next()
        model.setDates(LocalDate(2027, 5, 1), LocalDate(2027, 5, 5))
        model.next()
        model.editDates()
        model.setDates(LocalDate(2027, 5, 1), end)
        model.back()
        assertEquals(WizardStep.Where, model.state.value.step)
        model.next()
        assertEquals(WizardStep.When, model.state.value.step)
        return model
    }

    @Test
    fun tooLongDatesOpenCalendarAgain() = runTest(dispatcher) {
        val model = reopenedWithEnd(LocalDate(2028, 5, 2))
        assertTrue(model.state.value.tooLong)
        assertTrue(model.state.value.showsCalendar)

        // Исправленные даты календарь не закрывают: их ещё подтверждают.
        model.setDates(LocalDate(2027, 5, 1), LocalDate(2027, 5, 4))
        assertTrue(model.state.value.showsCalendar)
        model.next()
        assertEquals(listOf(2, 2), model.state.value.stays.map { it.days })
    }

    @Test
    fun tooFewDaysOpenCalendarAgain() = runTest(dispatcher) {
        val model = reopenedWithEnd(LocalDate(2027, 5, 1))
        assertTrue(model.state.value.tooFewDays)
        assertTrue(model.state.value.showsCalendar)
    }

    // --- Переходы ---

    @Test
    fun goingBackKeepsTheChoice() = runTest(dispatcher) {
        val model = withCities("Рим", "Осло")
        model.next()
        model.setDates(LocalDate(2027, 5, 1), LocalDate(2027, 5, 4))
        model.next()
        model.changeDays(1, more = true)

        model.back()
        assertEquals(WizardStep.Where, model.state.value.step)
        model.next()
        assertFalse(model.state.value.showsCalendar)
        assertEquals(listOf(1, 3), model.state.value.stays.map { it.days })

        // Город убрали — дни делятся заново на оставшиеся.
        model.back()
        model.removeCity(model.state.value.cities[0].key)
        assertEquals(listOf(4), model.state.value.stays.map { it.days })
    }

    @Test
    fun exitAsksOnlyWhenThereIsSomethingToLose() = runTest(dispatcher) {
        val empty = withCities()
        empty.back()
        assertTrue(empty.state.value.closed)

        val model = withCities("Рим")
        model.back()
        assertTrue(model.state.value.confirmingExit)
        assertFalse(model.state.value.closed)
        model.stay()
        assertEquals(listOf("Рим"), model.state.value.names())
        model.back()
        model.leave()
        assertTrue(model.state.value.closed)
    }
}
