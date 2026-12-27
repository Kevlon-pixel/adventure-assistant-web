package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.TripRepository
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.ui.DayLoad
import com.tripplanner.ui.RouteState
import com.tripplanner.ui.TripViewModel
import com.tripplanner.ui.dayOverview
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Перестановка соседних мест дня: порядок меняется, время остаётся за позицией. Ожидаемое время посчитано вручную. */
class TripSwapTest : ScreenModelTest() {
    private object NoOfflineMaps : OfflineMaps {
        override fun observe(tripId: String): Flow<OfflineMapState> = flowOf(OfflineMapState.NotSaved)

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) = Unit

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    /** День из мест «A», «B», «C»… с временем начала («10:00» или null) и длительностью в минутах. */
    private suspend fun Env.day(vararg places: Pair<String?, Int?>): String {
        val date = LocalDate(2027, 5, 1)
        val id = trips.saveTrip(null, "Калининград", null, date, date)
        places.forEachIndexed { index, (start, duration) ->
            val name = "${'A' + index}"
            val place = Place(
                id = name, name = name, category = "museum", lat = 54.0 + index, lon = 20.5,
                visitDurationMin = 60, popularity = 0.5,
            )
            trips.addPlace(id, place, dayIndex = 0)
            trips.setItemSchedule(idOf(id, name), start?.let(LocalTime::parse), duration)
        }
        return id
    }

    private suspend fun Env.idOf(tripId: String, name: String): String =
        trips.observeItems(tripId).first().single { it.item.placeId == name }.item.id

    /** План дня одной строкой: «A 10:00, B, C 13:00». */
    private suspend fun TripRepository.plan(tripId: String): String = observeItems(tripId).first()
        .joinToString { listOfNotNull(it.item.placeId, it.item.startTime?.toString()).joinToString(" ") }

    /** Меняет местами [first] и [second], зная дорогу в минутах: «B-A» — от B к A. */
    private suspend fun Env.swap(tripId: String, first: String, second: String, vararg roads: Pair<String, Int>) =
        trips.swapItems(
            idOf(tripId, first),
            idOf(tripId, second),
            roads.associate { (way, minutes) ->
                val (from, to) = way.split("-")
                (idOf(tripId, from) to idOf(tripId, to)) to minutes * 60.0
            },
        )

    private suspend fun Env.open(tripId: String, scope: CoroutineScope): TripViewModel =
        TripViewModel(tripId, trips, catalog, NoPhotos, NoOfflineMaps, scope).tracked()
            .also { model -> model.await { it.trip != null && it.items != null } }

    private suspend fun Env.press(model: TripViewModel, tripId: String, first: String, second: String) =
        model.swapItems(idOf(tripId, first), idOf(tripId, second))

    private suspend fun TripViewModel.awaitOrder(order: String) =
        await { state -> state.swapping == null && state.items.orEmpty().joinToString("") { it.item.placeId.orEmpty() } == order }

    /** Маршрут по запрошенным точкам; [minutes] — дорога между местами в минутах, «BA» — от B к A. */
    private fun route(body: String, minutes: Map<String, Int>, approximate: Boolean = false): Pair<HttpStatusCode, String> {
        val names = Regex("\"lat\":(\\d+)").findAll(body).map { 'A' + (it.groupValues[1].toInt() - 54) }.toList()
        val legs = names.zipWithNext { from, to -> """{"distance_m":100.0,"duration_s":${minutes.getValue("$from$to") * 60}.0}""" }
        return HttpStatusCode.OK to """{"profile":"foot","distance_m":100.0,"duration_s":60.0,"geometry":{"type":"LineString",
            "coordinates":[]},"legs":[${legs.joinToString()}],"approximate":$approximate}"""
    }

    // 1. Первое получает меньшее из двух времён, второе — конец первого и дорога в новом порядке.

    @Test
    fun secondPlaceStartsAfterFirstOneAndTheRoadBetweenThem() = runTest(dispatcher) {
        // Туда 24 минуты, обратно 22: нужна дорога именно в новом порядке.
        val env = Env { call, body -> if (call == "POST /routes") route(body, mapOf("AB" to 24, "BA" to 22)) else null }
        val id = env.day("10:00" to 60, "11:25" to 30)
        val model = env.open(id, backgroundScope)

        env.press(model, id, "A", "B")
        model.awaitOrder("BA")

        // 10:00 + 30 мин + 22 мин = 10:52, в плане время кратно пяти минутам.
        assertEquals("B 10:00, A 10:55", env.trips.plan(id))
    }

    @Test
    fun swapRepairsTheDayWhoseTimesWentBackwards() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val known = env.day("11:25" to 30, "10:00" to 60)
        env.swap(known, "A", "B", "B-A" to 22)
        // B с 10:00 до 11:00, дорога 22 минуты: 11:22.
        assertEquals("B 10:00, A 11:25", env.trips.plan(known))
    }

    @Test
    fun repairWithoutTheRoadKeepsTheGap() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.day("11:40" to 30, "10:00" to 60)
        env.swap(id, "A", "B")
        // B заканчивалось в 11:00, A начиналось в 11:40: между ними 40 минут.
        assertEquals("B 10:00, A 11:40", env.trips.plan(id))
    }

    // 2. Места до пары не меняются, после пары — только если к ним уже не успеть.

    @Test
    fun followingPlacesMoveOnlyWhenTheyCannotBeReached() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val reached = env.day("08:00" to 60, "10:00" to 60, "11:20" to 60, "13:00" to 60)
        env.swap(reached, "B", "C", "C-B" to 20, "B-D" to 40)
        // B заканчивается в 12:20, дорога 40 минут: к 13:00 успевают ровно.
        assertEquals("A 08:00, C 10:00, B 11:20, D 13:00", env.trips.plan(reached))
    }

    @Test
    fun latePlacesMoveAlongTheChain() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.day("08:00" to 60, "10:00" to 60, "11:20" to 60, "13:00" to 60, "14:05" to 60, "20:00" to 60)

        env.swap(id, "B", "C", "C-B" to 20, "B-D" to 50, "D-E" to 5, "E-F" to 30)

        // B до 12:20, к D приходят в 13:10; D до 14:10, к E — в 14:15; к F в 20:00 успевают.
        assertEquals("A 08:00, C 10:00, B 11:20, D 13:10, E 14:15, F 20:00", env.trips.plan(id))
    }

    // 3. Неизвестная дорога не выдумывается: остаётся прежний промежуток.

    @Test
    fun unknownRoadKeepsThePreviousGapForGood() = runTest(dispatcher) {
        var online = false
        val env = Env { call, body ->
            if (online && call == "POST /routes") route(body, mapOf("AB" to 5, "BA" to 5, "AC" to 5, "BC" to 5)) else null
        }
        val id = env.day("10:00" to 60, "11:25" to 30, "12:30" to 60)
        val model = env.open(id, backgroundScope)
        model.await { it.route is RouteState.Failed }

        env.press(model, id, "A", "B")
        model.awaitOrder("BAC")
        // Между местами было 25 минут: 10:30 + 25 мин. A заканчивается, как раньше B, в 11:55.
        assertEquals("B 10:00, A 10:55, C 12:30", env.trips.plan(id))

        model.await { it.route is RouteState.Failed }
        online = true
        model.retryRoute()
        assertIs<RouteState.Ready>(model.await { it.route is RouteState.Ready }.route)
        assertEquals("B 10:00, A 10:55, C 12:30", env.trips.plan(id))
    }

    @Test
    fun straightLineIsNotTakenForTheRoad() = runTest(dispatcher) {
        val env = Env { call, body ->
            if (call == "POST /routes") route(body, mapOf("AB" to 600, "BA" to 600), approximate = true) else null
        }
        val id = env.day("10:00" to 60, "11:25" to 30)
        val model = env.open(id, backgroundScope)

        env.press(model, id, "A", "B")
        model.awaitOrder("BA")

        assertEquals("B 10:00, A 10:55", env.trips.plan(id))
    }

    // 4. Время есть у одного или ни у кого.

    @Test
    fun singleTimeStaysAtItsPosition() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val first = env.day("10:00" to 60, null to 60)
        env.swap(first, "A", "B", "B-A" to 20)
        assertEquals("B 10:00, A", env.trips.plan(first))
    }

    @Test
    fun timeOfTheSecondStaysSecond() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.day(null to 60, "12:00" to 60)
        env.swap(id, "A", "B", "B-A" to 20)
        assertEquals("B, A 12:00", env.trips.plan(id))
    }

    @Test
    fun placesWithoutTimeOnlyChangeOrder() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.day(null to 60, null to 600, "09:00" to 60)
        env.swap(id, "A", "B", "B-A" to 20, "A-C" to 20)
        assertEquals("B, A, C 09:00", env.trips.plan(id))
    }

    // 5. За полночь время не уходит: оно остаётся за позициями, а день предупреждает о себе сам.

    @Test
    fun nothingIsMovedPastMidnight() = runTest(dispatcher) {
        val env = Env { call, body ->
            if (call == "POST /routes") route(body, mapOf("AB" to 10, "BA" to 10, "BC" to 10, "AC" to 10)) else null
        }
        // После обмена: B до 23:00, A в 23:10–00:10, C начиналось бы уже завтра.
        val id = env.day("20:00" to 60, "21:10" to 180, "23:30" to 30)
        val model = env.open(id, backgroundScope)

        env.press(model, id, "A", "B")
        model.awaitOrder("BAC")

        assertEquals("B 20:00, A 21:10, C 23:30", env.trips.plan(id))
        assertEquals(DayLoad.Overflow, model.await { it.dayOverview.total != null }.dayOverview.total?.load)
    }

    // 6. Повторный обмен и быстрые нажатия.

    @Test
    fun swappingBackRestoresOrderAndTime() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.day("10:00" to 60, "11:25" to 30)

        env.swap(id, "A", "B", "B-A" to 22)
        assertEquals("B 10:00, A 10:55", env.trips.plan(id))
        env.swap(id, "B", "A", "A-B" to 24)
        // 11:00 + 24 мин = 11:24.
        assertEquals("A 10:00, B 11:25", env.trips.plan(id))
    }

    @Test
    fun quickRepeatedPressesSwapOnce() = runTest(dispatcher) {
        val answer = CompletableDeferred<Unit>()
        val env = Env { call, body ->
            if (call == "POST /routes" && "\"lat\":55" in body.substringBefore("\"lat\":54")) answer.await()
            if (call == "POST /routes") route(body, mapOf("AB" to 24, "BA" to 22)) else null
        }
        val id = env.day("10:00" to 60, "11:25" to 30)
        val model = env.open(id, backgroundScope)
        val (a, b) = env.idOf(id, "A") to env.idOf(id, "B")

        // Дорога ещё строится, экран показывает прежний порядок.
        repeat(5) { model.swapItems(a, b) }
        answer.complete(Unit)
        model.awaitOrder("BA")
        // И ещё одно нажатие, сделанное по старому виду списка.
        model.swapItems(a, b)
        model.await { it.swapping == null }

        assertEquals("B 10:00, A 10:55", env.trips.plan(id))
    }

    // 7. Порядок и время — одна правка: без сети, с отправкой и после перезапуска.

    @Test
    fun orderAndTimeAreSavedAndSentTogether() = runTest(dispatcher) {
        var online = true
        val sent = mutableListOf<SyncRequest>()
        val env = Env { call, body ->
            if (!online || !call.contains("sync")) return@Env null
            val request = AppJson.decodeFromString(SyncRequest.serializer(), body).also { sent += it }
            HttpStatusCode.OK to AppJson.encodeToString(
                SyncResponse.serializer(),
                SyncResponse(10, request.trips, request.items, request.notes, places = emptyList(), rejected = emptyList()),
            )
        }
        env.signIn()
        val id = env.day("10:00" to 60, "11:25" to 30)
        env.sync.syncNow()
        assertTrue(env.store.dirtyItems(10).isEmpty())
        sent.clear()

        online = false
        env.swap(id, "A", "B")
        env.sync.syncNow()
        assertEquals("B 10:00, A 10:55", env.trips.plan(id))
        assertEquals(2, env.store.dirtyItems(10).size)

        online = true
        env.sync.syncNow()
        assertEquals(
            listOf("B" to (0 to LocalTime(10, 0)), "A" to (1 to LocalTime(10, 55))),
            sent.single().items.sortedBy { it.position }.map { it.placeId to (it.position to it.startTime) },
        )
        assertTrue(env.store.dirtyItems(10).isEmpty())
        // После перезапуска слой данных собирается заново над той же базой.
        assertEquals("B 10:00, A 10:55", TripRepository(env.store, env.sync).plan(id))
    }
}
