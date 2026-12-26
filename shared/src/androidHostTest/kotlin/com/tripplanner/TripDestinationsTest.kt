package com.tripplanner

import com.tripplanner.data.PlannedTripItem
import com.tripplanner.data.RowKind
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.SyncRejection
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripStart
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Города поездки: создание, хранение, обмен с сервером. */
class TripDestinationsTest : ScreenModelTest() {
    private val day = LocalDate(2027, 5, 1)
    private val hotel = TripStart("hotel", "Отель «Кайзерхоф»", 54.7065, 20.5150, hotelId = "17")
    private val kaliningrad = TripDestination(
        1, "Калининград", "Калининградская область", "RU", "Россия", 54.7065, 20.511, 15.0, days = 2, start = hotel,
    )
    private val zelenogradsk = TripDestination(null, "Зеленоградск", null, null, null, 54.96, 20.48, 5.0, days = 1, start = null)
    private val cities = listOf(kaliningrad, zelenogradsk)
    private val museum = Place(
        id = "place-1", name = "Музей янтаря", category = "museum", lat = 54.722, lon = 20.5226,
        visitDurationMin = 90, popularity = 0.8,
    )

    /** Слой данных с сервером-заглушкой, который отвечает только на синхронизацию. */
    private fun env(answer: (SyncRequest) -> SyncResponse) = Env { call, body ->
        if (call != "POST /sync") return@Env null
        val response = answer(AppJson.decodeFromString(SyncRequest.serializer(), body))
        HttpStatusCode.OK to AppJson.encodeToString(SyncResponse.serializer(), response)
    }

    private fun answer(
        trips: List<Trip>, cursor: Long = 10, rejected: List<SyncRejection> = emptyList(),
    ) = SyncResponse(cursor, trips, emptyList(), emptyList(), emptyList(), rejected)

    private fun Env.syncBodies() = bodies("POST /sync")

    private suspend fun Env.newTrip(planned: List<PlannedTripItem> = emptyList()) =
        trips.createTrip("Море", null, day, LocalDate(2027, 5, 3), cities, planned)

    @Test
    fun guestCreatesTripWithCitiesAndPlanOffline() = runTest {
        val env = Env { _, _ -> null }
        val id = env.trips.createTrip(
            "  Море ", " ", day, LocalDate(2027, 5, 3), cities,
            listOf(
                PlannedTripItem(museum, 0, "10:30", 60),
                PlannedTripItem(museum.copy(id = "place-2", name = "Променад"), 2, null, null),
                PlannedTripItem(museum.copy(id = "place-3", name = "Собор"), 0, "13:00", 45),
            ),
        )

        val trip = assertNotNull(env.trips.observeTrip(id).first())
        assertEquals("Море", trip.title)
        assertNull(trip.description)
        assertEquals(cities, trip.destinations)
        assertEquals(cities, env.trips.observeTrips().first().single().trip.destinations)
        val items = env.trips.observeItems(id).first()
        assertEquals(listOf("Музей янтаря", "Собор", "Променад"), items.map { it.title })
        assertEquals(listOf(0 to 0, 0 to 1, 2 to 0), items.map { it.item.dayIndex to it.item.position })
        assertEquals(listOf(LocalTime(10, 30), LocalTime(13, 0), null), items.map { it.item.startTime })
        assertTrue(env.store.hasDirty())
        assertTrue(env.calls.isEmpty())
    }

    @Test
    fun nothingIsCreatedIfThePlanIsBroken() = runTest {
        val env = Env { _, _ -> null }

        runCatching { env.newTrip(listOf(PlannedTripItem(museum, 0, "когда-нибудь", 60))) }

        assertTrue(env.trips.observeTrips().first().isEmpty())
    }

    @Test
    fun citiesAreSentAndConfirmed() = runTest {
        val env = env { answer(it.trips) }.apply { signIn() }
        val id = env.newTrip()

        assertTrue(env.sync.syncNow())

        val sent = AppJson.parseToJsonElement(env.syncBodies().single()).jsonObject["trips"]!!.jsonArray.single().jsonObject
        assertEquals(
            AppJson.parseToJsonElement(
                """[{"destination_id":1,"name":"Калининград","region":"Калининградская область","country_code":"RU",
                "country":"Россия","lat":54.7065,"lon":20.511,"radius_km":15.0,"days":2,"start":{"kind":"hotel",
                "name":"Отель «Кайзерхоф»","lat":54.7065,"lon":20.515,"hotel_id":"17"}},
                {"name":"Зеленоградск","lat":54.96,"lon":20.48,"radius_km":5.0,"days":1}]""",
            ),
            sent["destinations"],
        )
        assertFalse(env.store.hasDirty())
        assertEquals(cities, env.store.trip(id)?.destinations)
    }

    @Test
    fun citiesFromAnotherDeviceAreReadWithNumericHotelId() = runTest {
        val env = Env { _, _ ->
            HttpStatusCode.OK to """{"cursor":5,"items":[],"notes":[],"places":[],"rejected":[],"trips":[{"id":"t",
                "title":"Море","description":null,"start_date":"2027-05-01","end_date":"2027-05-01","cover_url":null,
                "updated_at":"2027-04-01T10:00:00Z","deleted_at":null,"destinations":[{"destination_id":1,
                "name":"Рим","region":null,"country_code":null,"country":null,"lat":41.9,"lon":12.5,"radius_km":10,
                "days":1,"start":{"kind":"hotel","name":null,"lat":41.9,"lon":12.5,"hotel_id":9007199254740993}},
                {"destination_id":null,"name":"Остия","region":null,"country_code":null,"country":null,"lat":41.7,
                "lon":12.3,"radius_km":2.5,"days":1,"start":{"kind":"point","name":null,"lat":41.7,"lon":12.3,
                "hotel_id":null}}]}]}"""
        }.apply { signIn() }

        assertTrue(env.sync.syncNow())

        val saved = env.store.trip("t")!!.destinations!!
        assertEquals(listOf("Рим", "Остия"), saved.map { it.name })
        assertEquals(listOf("9007199254740993", null), saved.map { it.start?.hotelId })
    }

    @Test
    fun answerWithoutTheFieldKeepsCitiesAndEmptyListClearsThem() = runTest {
        var received: List<TripDestination>? = null
        val env = env { request -> answer(request.trips.map { it.copy(destinations = received) }) }.apply { signIn() }
        val id = env.newTrip()

        env.sync.syncNow()
        assertFalse(env.store.hasDirty())
        assertEquals(cities, env.store.trip(id)?.destinations)

        received = emptyList()
        env.trips.saveTrip(id, "Море", null, day, day)
        env.sync.syncNow()
        assertEquals(emptyList(), env.store.trip(id)?.destinations)
    }

    @Test
    fun editingTripKeepsItsCities() = runTest {
        val env = env { answer(it.trips) }.apply { signIn() }
        val id = env.newTrip()

        env.trips.saveTrip(id, "Море и музеи", "Описание", day, day)

        assertEquals(cities, env.store.trip(id)?.destinations)
        env.sync.syncNow()
        assertTrue("Зеленоградск" in env.syncBodies().single())
    }

    @Test
    fun unknownCitiesAreNotMentionedInTheRequest() = runTest {
        val onServer = answer(emptyList())
        val env = env { request -> onServer.copy(trips = request.trips.map { it.copy(destinations = cities) }) }.apply { signIn() }
        // Поездка из базы прежней версии: её города приложению неизвестны.
        env.store.upsert(Trip("t", "Море", startDate = day, endDate = day, updatedAt = "t1"), dirty = false)

        env.trips.saveTrip("t", "Новое название", null, day, day)
        env.sync.syncNow()

        assertFalse("destinations" in env.syncBodies().single())
        assertEquals("Новое название" to cities, env.store.trip("t")!!.let { it.title to it.destinations })
    }

    @Test
    fun rejectedTripKeepsItsCities() = runTest {
        val env = env { request ->
            answer(
                request.trips.map { it.copy(title = "Прежняя", destinations = emptyList()) },
                rejected = request.trips.map { SyncRejection("trip", it.id, "invalid") },
            )
        }.apply { signIn() }
        val id = env.newTrip()

        env.sync.syncNow()

        assertEquals(cities, env.store.trip(id)?.destinations)
        assertNotNull(env.store.pendingStamp(RowKind.Trip, id))
    }

    @Test
    fun newerServerVersionReplacesCities() = runTest {
        val env = env { request -> answer(request.trips.map { it.copy(destinations = listOf(zelenogradsk), updatedAt = "2099-01-01T00:00:00Z") }) }
            .apply { signIn() }
        val id = env.newTrip()

        env.sync.syncNow()

        assertEquals(listOf(zelenogradsk), env.store.trip(id)?.destinations)
        assertFalse(env.store.hasDirty())
    }

    // --- Первая синхронизация после обновления приложения ---

    /**
     * База после обновления: курсор ушёл вперёд, у поездок ещё нет городов. Как настоящий сервер,
     * заглушка на запрос с начала не присылает удалённое.
     */
    private fun upgradedEnv(): Env {
        fun trip(id: String) = Trip(id, "Поездка $id", startDate = day, endDate = day, updatedAt = "t1")
        val env = env { request ->
            if (request.cursor == 0L) {
                answer(listOf(trip("clean"), trip("edited")).map { it.copy(destinations = cities) }, cursor = 50)
            } else {
                answer(request.trips.map { it.copy(destinations = cities) } + trip("gone").copy(deletedAt = "t2"), cursor = 50)
            }
        }
        env.store.upsert(trip("clean"), dirty = false)
        env.store.upsert(trip("gone"), dirty = false)
        env.store.upsert(trip("edited").copy(title = "Правка без сети", updatedAt = "t3"), dirty = true)
        env.store.putValue("sync_cursor", "42")
        env.store.putValue("refetch_trips", "1")
        return env
    }

    @Test
    fun citiesSavedEarlierArriveOnceAfterUpgrade() = runTest {
        val env = upgradedEnv().apply { signIn() }

        assertTrue(env.sync.syncNow())

        val requests = env.syncBodies().map { AppJson.decodeFromString(SyncRequest.serializer(), it) }
        assertEquals(listOf(0L, 42L), requests.map { it.cursor })
        // Запрос с начала ничего не отправляет, а правка уходит следом и не затирается.
        assertTrue(requests.first().trips.isEmpty())
        assertEquals("Правка без сети", requests.last().trips.single().title)
        assertEquals(cities, env.store.trip("clean")?.destinations)
        assertEquals("Правка без сети" to cities, env.store.trip("edited")!!.let { it.title to it.destinations })
        // Поездка, удалённая на другом устройстве, не осталась.
        assertNull(env.store.trip("gone"))
        assertEquals("50", env.store.value("sync_cursor"))

        env.sync.syncNow()
        assertEquals(3, env.syncBodies().size)
    }

    @Test
    fun failedRefetchIsRepeated() = runTest {
        var online = false
        val env = Env { _, _ ->
            if (online) HttpStatusCode.OK to AppJson.encodeToString(SyncResponse.serializer(), answer(emptyList())) else null
        }.apply { signIn() }
        env.store.putValue("sync_cursor", "42")
        env.store.putValue("refetch_trips", "1")

        assertFalse(env.sync.syncNow())
        online = true
        assertTrue(env.sync.syncNow())

        val cursors = env.syncBodies().map { AppJson.decodeFromString(SyncRequest.serializer(), it).cursor }
        assertEquals(listOf(0L, 0L, 42L), cursors)
    }
}
