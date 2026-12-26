package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.PlannedTripItem
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.RouteRequest
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.ui.RouteState
import com.tripplanner.ui.TripViewModel
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Способ передвижения хранится в поездке: на устройстве, на сервере и на экране. */
@OptIn(ExperimentalCoroutinesApi::class)
class TripTravelProfileTest : ScreenModelTest() {
    private object NoMaps : OfflineMaps {
        override fun observe(tripId: String): Flow<OfflineMapState> = flowOf(OfflineMapState.NotSaved)

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) = Unit

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    private val day = LocalDate(2027, 5, 1)
    private val early = "2026-04-01T10:00:00Z"
    private val farFuture = "2099-01-01T00:00:00Z"

    private fun trip(id: String = "t", profile: TravelProfile? = null, stamp: String = early) =
        Trip(id, "Море", startDate = day, endDate = day, updatedAt = stamp, destinations = emptyList(), travelProfile = profile)

    private fun answer(vararg trips: Trip) = SyncResponse(10, trips.toList(), emptyList(), emptyList(), emptyList(), emptyList())

    /** Вошедший пользователь и сервер; [modern] — сервер знает о способе и присылает поле всегда, даже null. */
    private fun env(modern: Boolean = true, server: (SyncRequest) -> SyncResponse) = Env { call, body ->
        if (call != "POST /sync") return@Env null
        val response = AppJson.encodeToJsonElement(
            SyncResponse.serializer(), server(AppJson.decodeFromString(SyncRequest.serializer(), body)),
        ).jsonObject
        val trips = response.getValue("trips").jsonArray.map { trip ->
            val fields = trip.jsonObject
            JsonObject(
                if (modern) fields + ("travel_profile" to (fields["travel_profile"] ?: JsonNull)) else fields - "travel_profile",
            )
        }
        HttpStatusCode.OK to JsonObject(response + ("trips" to JsonArray(trips))).toString()
    }.apply { signIn() }

    private fun Env.sentTrip() =
        AppJson.parseToJsonElement(bodies("POST /sync").last()).jsonObject.getValue("trips").jsonArray.single().jsonObject

    private fun Env.saved(id: String = "t") = store.trip(id)?.travelProfile

    // --- Обмен с сервером ---

    @Test
    fun chosenProfileIsSentAndConfirmed() = runTest {
        val env = env { answer(*it.trips.toTypedArray()) }
        val id = env.trips.createTrip("Море", null, day, day, emptyList(), emptyList(), TravelProfile.Car)

        assertTrue(env.sync.syncNow())

        assertEquals(JsonPrimitive("car"), env.sentTrip()["travel_profile"])
        assertEquals(TravelProfile.Car, env.saved(id))
        assertEquals(TravelProfile.Car, env.trips.observeTrips().first().single().trip.travelProfile)
        assertFalse(env.store.hasDirty())
    }

    @Test
    fun unknownProfileIsNotMentionedAndServerChoiceArrives() = runTest {
        val env = env { request -> answer(*request.trips.map { it.copy(travelProfile = TravelProfile.Car) }.toTypedArray()) }
        env.store.upsert(trip(), dirty = false)
        env.trips.saveTrip("t", "Новое название", null, day, day)

        env.sync.syncNow()

        assertFalse("travel_profile" in env.sentTrip())
        assertEquals(TravelProfile.Car, env.saved())
    }

    @Test
    fun oldServerDoesNotEraseTheChoiceAndNewOneCanClearIt() = runTest {
        for (modern in listOf(false, true)) {
            val env = env(modern) { answer(trip(stamp = farFuture)) }
            env.store.upsert(trip(profile = TravelProfile.Car), dirty = true)

            assertTrue(env.sync.syncNow())

            assertEquals(if (modern) null else TravelProfile.Car, env.saved(), "modern=$modern")
            assertFalse(env.store.hasDirty())
        }
    }

    @Test
    fun laterEditWins() = runTest {
        // Сервер вернул более позднюю правку другого устройства.
        val env = env { answer(trip(profile = TravelProfile.Foot, stamp = farFuture)) }
        env.store.upsert(trip(profile = TravelProfile.Car), dirty = true)
        env.sync.syncNow()
        assertEquals(TravelProfile.Foot, env.saved())

        // Способ сменили, пока шёл обмен: ответ на прежнюю правку новую не затирает.
        var during: () -> Unit = {}
        val busy = env { request -> during().let { answer(*request.trips.toTypedArray()) } }
        busy.store.upsert(trip(), dirty = true)
        during = {
            during = {}
            busy.store.upsert(trip(profile = TravelProfile.Car, stamp = "2026-04-01T10:00:05Z"), dirty = true)
        }
        busy.sync.syncNow()
        assertEquals(TravelProfile.Car, busy.saved())
        assertEquals(JsonPrimitive("car"), busy.sentTrip()["travel_profile"])
    }

    @Test
    fun reviewAfterUpgradeBringsOnlyUnknownProfiles() = runTest {
        val env = env { request ->
            if (request.cursor == 0L) {
                answer(trip("old", TravelProfile.Car), trip("mine", TravelProfile.Car), trip("none"))
            } else {
                answer(*request.trips.toTypedArray())
            }
        }
        env.store.upsert(trip("old"), dirty = false)
        env.store.upsert(trip("mine", TravelProfile.Foot, "2026-04-02T10:00:00Z"), dirty = true)
        env.store.upsert(trip("none"), dirty = false)
        env.store.putValue("sync_cursor", "42")
        env.store.putValue("refetch_trips", "1")

        assertTrue(env.sync.syncNow())

        assertEquals(TravelProfile.Car, env.saved("old"))
        assertEquals(TravelProfile.Foot, env.saved("mine"))
        assertNull(env.saved("none"))
        assertEquals("Море", env.store.trip("old")?.title)
        assertFalse(env.store.mayHaveUnsent())
    }

    @Test
    fun editingTripKeepsTheChoice() = runTest {
        val env = Env { _, _ -> null }
        env.store.upsert(trip(profile = TravelProfile.Car), dirty = false)

        env.trips.saveTrip("t", "Море и музеи", null, day, day)

        assertEquals(TravelProfile.Car, env.saved())
    }

    // --- Экран поездки ---

    private fun place(number: Int) = Place(
        "place-$number", "Место $number", category = "museum", lat = 54.7 + number / 100.0, lon = 20.5,
        visitDurationMin = 60, popularity = 0.5,
    )

    private fun router() = Env { call, body ->
        if (call != "POST /routes") return@Env null
        val profile = AppJson.parseToJsonElement(body).jsonObject["profile"]
        HttpStatusCode.OK to """{"profile":$profile,"distance_m":1.0,"duration_s":1.0,"geometry":{"type":"LineString",
            "coordinates":[[1,1],[2,2]]},"legs":[{"distance_m":1.0,"duration_s":1.0}],"approximate":false}"""
    }

    private suspend fun Env.newTrip(profile: TravelProfile?) = trips.createTrip(
        "Море", null, day, day, emptyList(), List(2) { PlannedTripItem(place(it), 0, null, null) }, profile,
    )

    private fun Env.open(id: String, scope: CoroutineScope) = TripViewModel(id, trips, catalog, NoPhotos, NoMaps, scope).tracked()

    private suspend fun TripViewModel.shownRoute() = (await { it.route is RouteState.Ready }.route as RouteState.Ready).route.profile

    private fun Env.requestedProfiles() =
        bodies("POST /routes").map { AppJson.decodeFromString(RouteRequest.serializer(), it).profile }

    @Test
    fun tripOpensWithItsOwnProfile() = runTest(dispatcher) {
        for ((chosen, shown) in listOf(TravelProfile.Car to TravelProfile.Car, null to TravelProfile.Foot)) {
            val env = router()
            val model = env.open(env.newTrip(chosen), backgroundScope)

            assertEquals(shown, model.shownRoute())
            assertEquals(shown, model.state.value.profile)
            // Маршрут другим способом по дороге не запрашивался.
            assertEquals(listOf(shown), env.requestedProfiles())
        }
    }

    @Test
    fun guestSwitchIsSavedAndRepeatedTapIsNotAnEdit() = runTest(dispatcher) {
        val env = router()
        val id = env.newTrip(null)
        val model = env.open(id, backgroundScope)
        model.shownRoute()
        val created = env.store.trip(id)!!

        // «Пешком» и так показано: выбирать нечего.
        model.setProfile(TravelProfile.Foot)
        model.setProfile(TravelProfile.Car)
        model.await { (it.route as? RouteState.Ready)?.route?.profile == TravelProfile.Car }
        val switched = env.store.trip(id)!!
        assertEquals(TravelProfile.Car, switched.travelProfile)
        assertTrue(switched.updatedAt > created.updatedAt)

        env.trips.setTravelProfile(id, TravelProfile.Car)
        assertEquals(switched, env.store.trip(id))

        // Открытая заново поездка помнит выбор.
        assertEquals(TravelProfile.Car, env.open(id, backgroundScope).shownRoute())
    }

    @Test
    fun lastOfQuickTapsWins() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.newTrip(null)
        val model = env.open(id, backgroundScope)
        model.await { it.trip != null }

        // Записи идут в настоящих фоновых потоках: порядок нарушается не каждый раз, поэтому пар много.
        repeat(200) {
            model.setProfile(TravelProfile.Foot)
            model.setProfile(TravelProfile.Car)
            repeat(3) {
                testScheduler.runCurrent()
                withContext(Dispatchers.Default) { delay(2) }
            }
            assertEquals(TravelProfile.Car, env.saved(id), "пара $it")
        }
    }

    @Test
    fun changedProfileIsSentWithoutOtherEdits() = runTest {
        val env = Env(backgroundScope) { _, _ -> null }.apply { signIn() }
        env.store.upsert(trip(), dirty = false)

        env.trips.setTravelProfile("t", TravelProfile.Car)

        repeat(200) {
            if (env.bodies("POST /sync").isNotEmpty()) return@repeat
            testScheduler.advanceTimeBy(1_000)
            withContext(Dispatchers.Default) { delay(5) }
        }
        assertEquals(JsonPrimitive("car"), env.sentTrip()["travel_profile"])
    }

    @Test
    fun sameProfileDoesNotMarkSentTripAsEdited() = runTest {
        val env = Env { _, _ -> null }
        env.store.upsert(trip("chosen", TravelProfile.Car), dirty = false)
        env.store.upsert(trip("unset"), dirty = false)

        env.trips.setTravelProfile("chosen", TravelProfile.Car)
        env.trips.setTravelProfile("unset", TravelProfile.Foot)
        env.trips.setTravelProfile("missing", TravelProfile.Car)
        assertFalse(env.store.hasDirty())

        env.trips.setTravelProfile("chosen", TravelProfile.Foot)
        assertEquals(TravelProfile.Foot, env.saved("chosen"))
        assertTrue(env.store.hasDirty())
    }
}
