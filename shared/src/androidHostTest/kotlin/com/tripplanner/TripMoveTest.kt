package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.ui.TripViewModel
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Перенос места на другой день и сокращение поездки: время в дне идёт по порядку. Ожидаемое время посчитано вручную. */
class TripMoveTest : ScreenModelTest() {
    private object NoOfflineMaps : OfflineMaps {
        override fun observe(tripId: String): Flow<OfflineMapState> = flowOf(OfflineMapState.NotSaved)

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) = Unit

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    private val start = LocalDate(2027, 5, 1)

    /** Поездка по дням; место — «имя время длительность», вместо неизвестного — «-». */
    private suspend fun Env.trip(vararg days: List<String>): String {
        val id = trips.saveTrip(null, "Калининград", null, start, LocalDate(2027, 5, days.size))
        days.forEachIndexed { day, places ->
            for ((name, time, duration) in places.map { it.split(" ") }) {
                val place = Place(
                    id = name, name = name, category = "museum", lat = 54.0 + (name[0] - 'A'), lon = 20.5,
                    visitDurationMin = 60, popularity = 0.5,
                )
                trips.addPlace(id, place, dayIndex = day)
                trips.setItemSchedule(
                    idOf(id, name), time.takeIf { it != "-" }?.let(LocalTime::parse), duration.toIntOrNull(),
                )
            }
        }
        return id
    }

    private suspend fun Env.idOf(tripId: String, name: String): String =
        trips.observeItems(tripId).first().single { it.item.placeId == name }.item.id

    /** План одной строкой, дни через «|»: «A 10:00, B | C 13:00». */
    private suspend fun Env.plan(tripId: String): String = trips.observeItems(tripId).first()
        .groupBy { it.item.dayIndex }.toList().sortedBy { it.first }
        .joinToString(" | ") { (_, day) ->
            day.joinToString { listOfNotNull(it.item.placeId, it.item.startTime?.toString()).joinToString(" ") }
        }

    /** Переносит [name] в день [day], зная дорогу в минутах: «A-B» — от A к B. */
    private suspend fun Env.move(tripId: String, name: String, day: Int, vararg roads: Pair<String, Int>) =
        trips.moveItemToDay(
            idOf(tripId, name),
            day,
            roads.associate { (way, minutes) ->
                val (from, to) = way.split("-")
                (idOf(tripId, from) to idOf(tripId, to)) to minutes * 60.0
            },
        )

    private suspend fun Env.open(tripId: String, scope: CoroutineScope): TripViewModel =
        TripViewModel(tripId, trips, catalog, NoPhotos, NoOfflineMaps, scope).tracked()
            .also { model -> model.await { it.trip != null && it.items != null } }

    /** Маршрут, где каждый отрезок занимает [minutes]. */
    private fun route(body: String, minutes: Int, approximate: Boolean = false): Pair<HttpStatusCode, String> {
        val legs = List(body.split("\"lat\"").size - 2) { """{"distance_m":100.0,"duration_s":${minutes * 60}.0}""" }
        return HttpStatusCode.OK to """{"profile":"foot","distance_m":100.0,"duration_s":60.0,"geometry":{"type":"LineString",
            "coordinates":[]},"legs":[${legs.joinToString()}],"approximate":$approximate}"""
    }

    // Успевают — время остаётся.

    @Test
    fun reachableTimeIsKept() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 10:00 60"), listOf("B 11:22 60"))
        // A заканчивается в 11:00, дорога 22 минуты: успевают ровно.
        env.move(id, "B", 0, "A-B" to 22)
        assertEquals("A 10:00, B 11:22", env.plan(id))
    }

    // Не успевают — после конца предыдущего и дороги, вверх до пяти минут.

    @Test
    fun lateTimeMovesAfterThePreviousPlaceAndTheRoad() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 10:00 60", "B 12:00 45"), listOf("C 09:00 60", "D 15:00 60"))
        // B до 12:45, дорога 22 минуты: 13:07. Оставшийся в своём дне D не меняется.
        env.move(id, "C", 0, "A-B" to 10, "B-C" to 22)
        assertEquals("A 10:00, B 12:00, C 13:10 | D 15:00", env.plan(id))
    }

    @Test
    fun roadIsAskedForTheNewDay() = runTest(dispatcher) {
        val env = Env { call, body -> if (call == "POST /routes") route(body, minutes = 22) else null }
        val id = env.trip(listOf("A 10:00 60"), listOf("B 09:00 60"))
        val model = env.open(id, backgroundScope)

        model.moveItemToDay(env.idOf(id, "B"), 0)
        model.await { it.movingToDay.isEmpty() && it.items.orEmpty().all { item -> item.item.dayIndex == 0 } }

        assertEquals("A 10:00, B 11:25", env.plan(id))
    }

    // Дорога неизвестна — сразу после конца предыдущего.

    @Test
    fun unknownRoadIsNotInvented() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 10:00 47"), listOf("B 09:00 60"))
        val model = env.open(id, backgroundScope)

        model.moveItemToDay(env.idOf(id, "B"), 0)
        model.await { it.movingToDay.isEmpty() && it.items.orEmpty().all { item -> item.item.dayIndex == 0 } }

        assertEquals("A 10:00, B 10:47", env.plan(id))
    }

    @Test
    fun straightLineIsNotTakenForTheRoad() = runTest(dispatcher) {
        val env = Env { call, body -> if (call == "POST /routes") route(body, minutes = 600, approximate = true) else null }
        val id = env.trip(listOf("A 10:00 60"), listOf("B 09:00 60"))
        val model = env.open(id, backgroundScope)

        model.moveItemToDay(env.idOf(id, "B"), 0)
        model.await { it.movingToDay.isEmpty() && it.items.orEmpty().all { item -> item.item.dayIndex == 0 } }

        assertEquals("A 10:00, B 11:00", env.plan(id))
    }

    // Времени нет — не появляется.

    @Test
    fun placeWithoutTimeStaysWithoutIt() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 10:00 60"), listOf("B - 60"))
        env.move(id, "B", 0, "A-B" to 22)
        assertEquals("A 10:00, B", env.plan(id))
    }

    @Test
    fun dayWithoutTimesDoesNotChangeTheTime() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A - 60"), listOf("B 09:00 60"))
        env.move(id, "B", 0, "A-B" to 22)
        assertEquals("A, B 09:00", env.plan(id))
    }

    @Test
    fun placeWithoutTimeBeforeTheLastOneStillTakesTime() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 10:00 60", "B - 30"), listOf("C 09:00 60"))
        env.move(id, "C", 0, "A-B" to 10, "B-C" to 13)
        // A до 11:00, дорога 10, B до 11:40, дорога 13: 11:53.
        assertEquals("A 10:00, B, C 11:55", env.plan(id))
    }

    // За полночь — последним и без времени.

    @Test
    fun placeThatWouldStartTomorrowLosesItsTime() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 22:00 90"), listOf("B 09:00 60"))
        // 23:30 и 26 минут — 23:56, вверх до пяти минут это уже полночь.
        env.move(id, "B", 0, "A-B" to 26)
        assertEquals("A 22:00, B", env.plan(id))
    }

    // У предыдущего неизвестна длительность: известно только, что раньше него не начать.

    @Test
    fun previousPlaceWithoutDurationCountsFromItsStart() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val kept = env.trip(listOf("A 10:00 -"), listOf("B 10:30 60"))
        env.move(kept, "B", 0, "A-B" to 22)
        assertEquals("A 10:00, B 10:30", env.plan(kept))
    }

    @Test
    fun placeIsNotPutBeforeThePreviousOneWithoutDuration() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 10:00 -"), listOf("B 09:00 60"))
        env.move(id, "B", 0, "A-B" to 22)
        assertEquals("A 10:00, B 10:25", env.plan(id))
    }

    // В дне, где время уже шло не по порядку, считается от самого позднего конца.

    @Test
    fun latestEndMattersInTheDayThatWentBackwards() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 11:25 60", "B 10:00 60"), listOf("C 09:00 60"))
        env.move(id, "C", 0)
        assertEquals("A 11:25, B 10:00, C 12:25", env.plan(id))
    }

    // Быстрые нажатия.

    @Test
    fun quickMovesOfOnePlaceAndOfAnotherDoNotSpoilTheTime() = runTest(dispatcher) {
        val answer = CompletableDeferred<Unit>()
        val env = Env { call, body ->
            if (call != "POST /routes") return@Env null
            if (body.split("\"lat\"").size > 2) answer.await()
            route(body, minutes = 20)
        }
        val id = env.trip(listOf("A 10:00 60"), listOf("B 09:00 60"), listOf("C 09:30 60"))
        val model = env.open(id, backgroundScope)
        val (b, c) = env.idOf(id, "B") to env.idOf(id, "C")

        // Второй раз то же место и другой день: первый перенос ещё не закончен.
        model.moveItemToDay(b, 0)
        model.moveItemToDay(b, 2)
        model.moveItemToDay(c, 0)
        answer.complete(Unit)
        model.await { it.movingToDay.isEmpty() && it.items.orEmpty().all { item -> item.item.dayIndex == 0 } }

        // B: 11:00 и 20 минут, до 12:20; C: не раньше конца B.
        val (first, second, third) = env.trips.observeItems(id).first().map { it.item }
        assertEquals(listOf("A", "B", "C"), listOf(first, second, third).map { it.placeId })
        assertEquals(LocalTime(11, 20), second.startTime)
        assertTrue(third.startTime!! >= LocalTime(12, 20))
    }

    @Test
    fun dayRemovedMeanwhileIsReplacedByTheLastOne() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(listOf("A 10:00 60", "B 11:00 30"), listOf("C 09:00 60"), listOf("D 09:00 60"))
        env.trips.saveTrip(id, "Калининград", null, start, LocalDate(2027, 5, 2))
        env.move(id, "B", 2)
        // D переехало в день с C: 10:00. B встаёт за ним.
        assertEquals("A 10:00 | C 09:00, D 10:00, B 11:00", env.plan(id))
    }

    // Сокращение поездки: по очереди и без дороги.

    @Test
    fun shorteningPutsPlacesOneAfterAnother() = runTest(dispatcher) {
        val asked = mutableListOf<String>()
        val env = Env { call, _ -> null.also { asked += call } }
        val id = env.trip(
            listOf("A 10:00 60"),
            listOf("B 09:00 90", "C - 30", "D 20:00 60"),
            listOf("E 12:00 200", "F 13:00 60"),
        )

        env.trips.saveTrip(id, "Калининград", null, start, start)

        // B после A в 11:00 до 12:30, C до 13:00, D успевает к 20:00 и до 21:00,
        // E в 21:00 до 00:20, F начиналось бы уже завтра.
        assertEquals("A 10:00, B 11:00, C, D 20:00, E 21:00, F", env.plan(id))
        assertTrue(asked.none { "routes" in it })
    }

    // Одна правка: без сети и с отправкой.

    @Test
    fun dayAndTimeAreSentTogether() = runTest(dispatcher) {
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
        val id = env.trip(listOf("A 10:00 60"), listOf("B 09:00 60"))
        env.sync.syncNow()
        sent.clear()

        online = false
        env.move(id, "B", 0)
        env.sync.syncNow()
        assertEquals(1, env.store.dirtyItems(10).size)

        online = true
        env.sync.syncNow()
        val item = sent.single().items.single()
        assertEquals(listOf("B", 0, 1, LocalTime(11, 0)), listOf(item.placeId, item.dayIndex, item.position, item.startTime))
        assertTrue(env.store.dirtyItems(10).isEmpty())
        assertEquals("A 10:00, B 11:00", env.plan(id))
    }
}
