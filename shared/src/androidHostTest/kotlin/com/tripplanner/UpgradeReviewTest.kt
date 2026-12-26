package com.tripplanner

import com.tripplanner.data.EditsRejectedException
import com.tripplanner.data.RowKind
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.SyncRejection
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/**
 * Первая синхронизация после обновления со старой версии. Та снимала пометку «не отправлено»
 * с правок, которые сервер отклонил: такие строки выглядят отправленными, а на сервере их нет.
 */
class UpgradeReviewTest : ScreenModelTest() {
    private val day = LocalDate(2027, 5, 1)
    private val early = "2026-04-01T10:00:00Z"
    private val late = "2026-04-02T10:00:00Z"
    private val latest = "2026-04-03T10:00:00Z"
    private val cities = listOf(TripDestination(1, "Калининград", lat = 54.7, lon = 20.5, radiusKm = 15.0, days = 1))
    private val gate = Place(
        id = "gone-place", name = "Ворота", category = "gate", lat = 54.72, lon = 20.53,
        visitDurationMin = 20, popularity = 0.1,
    )

    /** Сервер по правилам настоящего: порядок изменений, пределы длины, победа более поздней правки. */
    private class Server {
        val trips = linkedMapOf<String, Pair<Long, Trip>>()
        val items = linkedMapOf<String, Pair<Long, TripItem>>()
        val notes = linkedMapOf<String, Pair<Long, TripNote>>()
        val requests = mutableListOf<SyncRequest>()
        var online = true
        var afterAnswer: () -> Unit = {}
        private var seq = 0L

        fun put(trip: Trip) = trips.set(trip.id, ++seq to trip)

        fun put(item: TripItem) = items.set(item.id, ++seq to item)

        fun put(note: TripNote) = notes.set(note.id, ++seq to note)

        val cursor: Long get() = seq

        fun answer(request: SyncRequest): SyncResponse {
            requests += request
            val rejected = mutableListOf<SyncRejection>()
            val stale = mutableSetOf<String>()
            for (trip in request.trips) {
                val known = trips[trip.id]?.second
                when {
                    trip.title.length > 200 -> rejected += SyncRejection("trip", trip.id, "invalid")
                    known != null && known.updatedAt >= trip.updatedAt -> stale += trip.id
                    else -> put(trip.copy(destinations = trip.destinations ?: known?.destinations.orEmpty()))
                }
            }
            for (item in request.items) {
                val known = items[item.id]?.second
                when {
                    item.tripId !in trips -> rejected += SyncRejection("item", item.id, "parent_rejected")
                    item.placeId == "gone-place" && item.deletedAt == null ->
                        rejected += SyncRejection("item", item.id, "place_not_found")
                    known != null && known.updatedAt >= item.updatedAt -> stale += item.id
                    else -> put(item)
                }
            }
            for (note in request.notes) {
                val known = notes[note.id]?.second
                when {
                    note.tripId !in trips -> rejected += SyncRejection("note", note.id, "parent_rejected")
                    note.text.length > 20_000 -> rejected += SyncRejection("note", note.id, "invalid")
                    known != null && known.updatedAt >= note.updatedAt -> stale += note.id
                    else -> put(note)
                }
            }
            // На запрос с начала сервер не присылает удалённое.
            val all = request.cursor == 0L
            fun alive(tripId: String) = trips[tripId]?.second?.deletedAt == null
            return SyncResponse(
                seq,
                trips.values.filter { (n, row) -> if (all) row.deletedAt == null else n > request.cursor || row.id in stale }.map { it.second },
                items.values.filter { (n, row) ->
                    if (all) row.deletedAt == null && alive(row.tripId) else n > request.cursor || row.id in stale
                }.map { it.second },
                notes.values.filter { (n, row) ->
                    if (all) row.deletedAt == null && alive(row.tripId) else n > request.cursor || row.id in stale
                }.map { it.second },
                emptyList(),
                rejected,
            )
        }
    }

    private val server = Server()

    private val env = Env { call, body ->
        if (call != "POST /sync" || !server.online) return@Env null
        val answer = server.answer(AppJson.decodeFromString(SyncRequest.serializer(), body))
        server.afterAnswer()
        HttpStatusCode.OK to AppJson.encodeToString(SyncResponse.serializer(), answer)
    }.apply { signIn() }

    private fun trip(id: String, title: String = id, stamp: String = early) =
        Trip(id, title, startDate = day, endDate = day, updatedAt = stamp)

    private fun item(id: String, tripId: String, placeId: String?, stamp: String = early) =
        TripItem(id, tripId, placeId, dayIndex = 0, position = 0, updatedAt = stamp)

    private fun note(id: String, tripId: String, text: String, stamp: String = early) =
        TripNote(id, tripId, text = text, createdAt = early, updatedAt = stamp)

    /** Всё, что сервер знал до этого момента, старое приложение уже получило. */
    private fun upgraded() {
        env.session.dataOwnerId = "user-1"
        env.store.putValue("sync_cursor", server.cursor.toString())
        env.store.putValue("refetch_trips", "1")
    }

    @Test
    fun rejectedTextsSurviveAndAreAskedAboutOnLogout() = runTest {
        val title = "Я".repeat(250)
        val text = "ж".repeat(20_001)
        server.put(trip("t").copy(destinations = cities))
        server.put(note("n", "t", "Прежняя заметка"))
        env.store.upsert(trip("t", title, late), dirty = false)
        env.store.upsert(note("n", "t", text, late), dirty = false)
        upgraded()

        assertTrue(env.sync.syncNow())

        val saved = env.store.trip("t")!!
        assertEquals(title to cities, saved.title to saved.destinations)
        assertEquals(text, env.store.note("n")?.text)
        // Пользователь узнаёт об отказе, а выход без его согласия ничего не стирает.
        assertIs<EditsRejectedException>(env.sync.state.value.error)
        assertFalse(env.auth.logout())
        assertEquals(title, env.store.trip("t")?.title)

        // Исправленное уходит на сервер.
        env.trips.saveTrip("t", "Короткое", null, day, day)
        env.sync.syncNow()
        assertEquals("Короткое" to cities, server.trips["t"]!!.second.let { it.title to it.destinations })
    }

    @Test
    fun itemOfRemovedPlaceKeepsItsName() = runTest {
        env.store.savePlaces(listOf(gate))
        server.put(trip("t").copy(destinations = cities))
        server.put(item("i", "t", placeId = null))
        env.store.upsert(trip("t"), dirty = false)
        env.store.upsert(item("i", "t", "gone-place"), dirty = false)
        upgraded()

        assertTrue(env.sync.syncNow())

        assertEquals("Ворота", env.trips.observeItems("t").first().single().title)
        assertNull(env.store.pendingStamp(RowKind.Item, "i"))
        assertEquals(cities, env.store.trip("t")?.destinations)
    }

    @Test
    fun reviewTakesOnlyUnknownCities() = runTest {
        val mine = listOf(cities.single().copy(name = "Светлогорск"))
        server.put(trip("known", "Другое название").copy(destinations = cities))
        server.put(trip("edited").copy(destinations = cities))
        env.store.upsert(trip("known").copy(destinations = mine), dirty = false)
        env.store.upsert(trip("edited", "Правка без сети", late), dirty = true)
        upgraded()
        server.online = false
        assertFalse(env.sync.syncNow())
        assertNull(env.store.trip("edited")?.destinations)

        server.online = true
        assertTrue(env.sync.syncNow())

        assertEquals("known" to mine, env.store.trip("known")!!.let { it.title to it.destinations })
        assertEquals("Правка без сети" to cities, env.store.trip("edited")!!.let { it.title to it.destinations })
        assertEquals("Правка без сети" to cities, server.trips["edited"]!!.second.let { it.title to it.destinations })
        assertFalse(env.store.mayHaveUnsent())
    }

    @Test
    fun tripMissingOnTheServerIsSentAgainWithItsContent() = runTest {
        env.store.upsert(trip("t", "Не принята раньше"), dirty = false)
        env.store.upsert(item("i", "t", "place"), dirty = false)
        env.store.upsert(note("n", "t", "Заметка"), dirty = false)
        upgraded()

        assertTrue(env.sync.syncNow())

        assertEquals(listOf("Не принята раньше"), server.trips.values.map { it.second.title })
        assertEquals(setOf("i") to setOf("n"), server.items.keys to server.notes.keys)
        assertFalse(env.store.mayHaveUnsent())
    }

    @Test
    fun tripStillRejectedWaitsForTheUser() = runTest {
        val title = "Я".repeat(250)
        env.store.upsert(trip("t", title), dirty = false)
        env.store.upsert(item("i", "t", "place"), dirty = false)
        upgraded()

        env.sync.syncNow()

        assertTrue(server.trips.isEmpty())
        assertNotNull(env.store.pendingStamp(RowKind.Trip, "t"))
        assertNotNull(env.store.pendingStamp(RowKind.Item, "i"))
        assertFalse(env.auth.logout())
        assertEquals(title, env.store.trip("t")?.title)
    }

    @Test
    fun rowsDeletedOnTheServerDoNotComeBack() = runTest {
        for (id in listOf("gone", "kept")) {
            server.put(trip(id))
            server.put(item("$id-i", id, "place"))
            server.put(note("$id-n", id, "Заметка"))
            env.store.upsert(trip(id), dirty = false)
            env.store.upsert(item("$id-i", id, "place"), dirty = false)
            env.store.upsert(note("$id-n", id, "Заметка"), dirty = false)
        }
        upgraded()
        // Пока старое приложение не запускали, на другом устройстве удалили поездку и отдельный пункт.
        server.put(trip("gone", stamp = late).copy(deletedAt = late))
        server.put(item("kept-i", "kept", "place", late).copy(deletedAt = late))

        assertTrue(env.sync.syncNow())

        assertNull(env.store.trip("gone"))
        assertNull(env.store.item("gone-i"))
        assertNull(env.store.note("gone-n"))
        assertNull(env.store.item("kept-i"))
        assertEquals("Заметка", env.store.note("kept-n")?.text)
        // Ничего из удалённого обратно не отправлялось.
        assertTrue(server.requests.all { it.trips.isEmpty() && it.items.isEmpty() && it.notes.isEmpty() })
        assertFalse(env.store.mayHaveUnsent())
    }

    @Test
    fun missedDeletionWinsOverTheOlderLocalRow() = runTest {
        env.store.upsert(trip("t"), dirty = false)
        // Удаление, которое устройство когда-то пропустило: курсор уже дальше него.
        server.put(trip("t", stamp = late).copy(deletedAt = late))
        upgraded()

        env.sync.syncNow()

        assertNull(env.store.trip("t"))
        assertEquals(late, server.trips["t"]!!.second.deletedAt)
    }

    @Test
    fun newerServerEditStillReplacesTheRejectedOne() = runTest {
        server.put(trip("t"))
        env.store.upsert(trip("t", "Я".repeat(250), late), dirty = false)
        upgraded()
        server.put(trip("t", "Правка на другом устройстве", latest).copy(destinations = cities))

        env.sync.syncNow()

        assertEquals("Правка на другом устройстве", env.store.trip("t")?.title)
        assertFalse(env.store.mayHaveUnsent())
    }

    @Test
    fun logoutBeforeTheReviewAsksFirst() = runTest {
        env.store.upsert(trip("t", "Я".repeat(250), late), dirty = false)
        upgraded()
        server.online = false

        assertFalse(env.auth.logout())
        assertNotNull(env.store.trip("t"))

        assertTrue(env.auth.logout(discardUnsent = true))
        assertNull(env.store.trip("t"))
        assertFalse(env.store.mayHaveUnsent())
    }

    @Test
    fun reviewIsRepeatedIfTheExchangeAfterItFails() = runTest {
        var calls = 0
        val flaky = Env { _, body ->
            if (++calls == 2) return@Env null
            HttpStatusCode.OK to AppJson.encodeToString(
                SyncResponse.serializer(), server.answer(AppJson.decodeFromString(SyncRequest.serializer(), body)),
            )
        }.apply { signIn() }
        flaky.store.upsert(trip("t", "Я".repeat(250)), dirty = false)
        flaky.store.putValue("sync_cursor", "42")
        flaky.store.putValue("refetch_trips", "1")

        assertFalse(flaky.sync.syncNow())
        assertTrue(flaky.store.mayHaveUnsent())
        assertTrue(flaky.sync.syncNow())

        assertNotNull(flaky.store.pendingStamp(RowKind.Trip, "t"))
        assertFalse(flaky.store.needsReview)
    }

    @Test
    fun rejectedEditOlderThanTheServerVersionIsAskedAboutOnLogout() = runTest {
        // Часы устройства отстают: правка сделана поверх версии сервера, но время у неё более раннее.
        server.put(trip("t", stamp = late))
        server.put(item("i", "t", "place", late))
        server.put(note("n", "t", "На сервере", late))
        env.store.upsert(trip("t", stamp = late), dirty = false)
        env.store.upsert(item("i", "t", "place", late), dirty = false)
        env.store.upsert(note("n", "t", "Отклонённая", early), dirty = false)
        upgraded()

        assertTrue(env.sync.syncNow())
        assertFalse(env.auth.logout())

        assertEquals("Отклонённая", env.store.note("n")?.text)
        assertEquals("На сервере", server.notes["n"]!!.second.text)
        assertTrue(server.requests.all { it.trips.isEmpty() && it.items.isEmpty() && it.notes.isEmpty() })

        // Исправленная правка уходит, и спрашивать больше не о чем.
        env.trips.saveNote("n", "t", "Исправленная")
        env.sync.syncNow()
        assertEquals("Исправленная", server.notes["n"]!!.second.text)
        assertTrue(env.auth.logout())
    }

    @Test
    fun newerServerVersionsReceivedAfterTheReviewAreNotAskedAbout() = runTest {
        env.store.upsert(trip("t"), dirty = false)
        env.store.upsert(note("n", "t", "Прежняя"), dirty = false)
        upgraded()
        server.put(trip("t", "Новее", late))
        server.put(note("n", "t", "Новее", late))

        assertTrue(env.sync.syncNow())

        assertEquals("Новее", env.store.note("n")?.text)
        assertFalse(env.store.mayHaveUnsent())
    }

    @Test
    fun rowsReplacedWhileReviewingAreNotSentBack() = runTest {
        server.put(trip("parent"))
        env.store.upsert(trip("parent"), dirty = false)
        env.store.upsert(trip("t"), dirty = false)
        env.store.upsert(item("i", "parent", "place"), dirty = false)
        env.store.upsert(note("n", "parent", "Прежняя"), dirty = false)
        upgraded()
        // Между сверкой и обменом строки появились на сервере: их записало другое устройство.
        server.afterAnswer = {
            server.afterAnswer = {}
            server.put(trip("t", "С другого устройства", late))
            server.put(item("i", "parent", "place", late))
            server.put(note("n", "parent", "С другого устройства", late))
        }

        assertTrue(env.sync.syncNow())

        assertEquals("С другого устройства", env.store.trip("t")?.title)
        assertEquals("С другого устройства", env.store.note("n")?.text)
        assertTrue(server.requests.all { it.trips.isEmpty() && it.items.isEmpty() && it.notes.isEmpty() })
        assertFalse(env.store.mayHaveUnsent())
    }

    @Test
    fun registrationBeforeTheReviewAsksFirst() = runTest {
        env.store.upsert(trip("t", "Я".repeat(250), late), dirty = false)
        upgraded()
        // Вход истёк сам: данные аккаунта остались на устройстве.
        env.session.clear()

        assertFalse(env.auth.register("new@example.com", "password", "Новый"))

        assertTrue(env.calls.isEmpty())
        assertNotNull(env.store.trip("t"))
    }
}
