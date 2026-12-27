package com.tripplanner

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.MapArea
import com.tripplanner.data.MapPreferences
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.AppJson
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.active
import com.tripplanner.model.archived
import com.tripplanner.ui.ArchiveViewModel
import com.tripplanner.ui.CatalogCities
import com.tripplanner.ui.CatalogViewModel
import com.tripplanner.ui.PlaceViewModel
import com.tripplanner.ui.ProfileViewModel
import com.tripplanner.ui.TripEditViewModel
import com.tripplanner.ui.TripViewModel
import com.tripplanner.ui.TripsViewModel
import io.ktor.http.HttpStatusCode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Архив поездок: что в нём лежит, как туда попадают и возвращаются, чего архивные поездки не касаются. */
@OptIn(ExperimentalCoroutinesApi::class)
class TripArchiveTest : ScreenModelTest() {
    private object NoMaps : OfflineMaps {
        override fun observe(tripId: String): Flow<OfflineMapState> = flowOf(OfflineMapState.NotSaved)

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) = Unit

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    private val today = LocalDate(2027, 5, 10)
    private val yesterday = today.minus(1, DateTimeUnit.DAY)
    private val tomorrow = today.plus(1, DateTimeUnit.DAY)
    private val early = "2026-04-01T10:00:00Z"
    private val farFuture = "2099-01-01T00:00:00Z"

    private fun trip(id: String = "t", end: LocalDate = tomorrow, archived: Boolean? = null, stamp: String = early) = Trip(
        id, id, startDate = LocalDate(2027, 5, 1), endDate = end, updatedAt = stamp, archived = archived,
        destinations = listOf(TripDestination(name = "Город $id", lat = 1.0, lon = 1.0, radiusKm = 10.0, days = 1)),
    )

    /** Без сети и без входа: архиву не нужно ни то, ни другое. */
    private fun offline(vararg trips: Trip) = Env { _, _ -> null }.apply { trips.forEach { store.upsert(it, dirty = false) } }

    private fun Env.screen(id: String = "t") = TripViewModel(
        id, trips, catalog, NoPhotos, NoMaps, CoroutineScope(Dispatchers.Default), today,
    ).tracked()

    private suspend fun Env.active() = trips.observeTrips().first().active(today).map { it.trip.id }

    private suspend fun Env.archive() = trips.observeTrips().first().archived(today).map { it.trip.id }

    /** Вошедший и сервер; [modern] — сервер знает об архиве и присылает признак всегда. */
    private fun server(
        modern: Boolean = true,
        driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) },
        answer: (SyncRequest) -> List<Trip>,
    ) = Env(driver = driver) { call, body ->
        if (call != "POST /sync") return@Env null
        val trips = answer(AppJson.decodeFromString(SyncRequest.serializer(), body))
        val response = AppJson.encodeToJsonElement(
            SyncResponse.serializer(), SyncResponse(10, trips, emptyList(), emptyList(), emptyList(), emptyList()),
        ).jsonObject
        val rows = response.getValue("trips").jsonArray.map { it.jsonObject }.map { row ->
            JsonObject(if (modern) row + ("archived" to (row["archived"] ?: JsonPrimitive(false))) else row - "archived")
        }
        HttpStatusCode.OK to JsonObject(response + ("trips" to JsonArray(rows))).toString()
    }.apply { signIn() }

    // --- Что лежит в архиве ---

    @Test
    fun lastDayIsStillActive() {
        assertEquals(
            listOf(true, false, false),
            listOf(yesterday, today, tomorrow).map { trip(end = it).isArchived(today) },
        )
        assertTrue(listOf(yesterday, today, tomorrow).all { trip(end = it, archived = true).isArchived(today) })
        assertTrue(trip(end = yesterday, archived = false).isArchived(today))
    }

    @Test
    fun listAndArchiveShareTheTripsAndFollowTheDate() = runTest(dispatcher) {
        val env = offline(trip("over", yesterday), trip("last", today), trip("next"), trip("put", archived = true))
        val list = TripsViewModel(env.trips, env.sync, today).tracked()
        val archive = ArchiveViewModel(env.trips, today).tracked()

        assertEquals(setOf("last", "next"), list.await { it.trips != null }.trips!!.map { it.trip.id }.toSet())
        assertEquals(setOf("over", "put"), archive.await { it.trips != null }.trips!!.map { it.trip.id }.toSet())

        // Наступила полночь, и на экран вернулись.
        list.setToday(tomorrow)
        archive.setToday(tomorrow)
        assertEquals(listOf("next"), list.state.value.trips!!.map { it.trip.id })
        assertEquals(setOf("over", "put", "last"), archive.state.value.trips!!.map { it.trip.id }.toSet())
    }

    @Test
    fun recentTripsComeFirstInTheArchive() = runTest(dispatcher) {
        val old = trip("old", LocalDate(2026, 5, 2)).copy(startDate = LocalDate(2026, 5, 1))
        val env = offline(old, trip("recent", yesterday))
        val archive = ArchiveViewModel(env.trips, today).tracked()
        assertEquals(listOf("recent", "old"), archive.await { it.trips != null }.trips!!.map { it.trip.id })
    }

    @Test
    fun profileCountsTheArchive() = runTest(dispatcher) {
        val env = offline(trip("over", yesterday), trip("last", today), trip("put", archived = true))
        val model = ProfileViewModel(
            env.auth, env.catalog, env.push, MapPreferences(MapSettings()), env.session, env.trips, today,
        ).tracked()
        assertEquals(0, model.state.value.archivedCount)
        assertEquals(2, model.await { it.trips.isNotEmpty() }.archivedCount)
        model.setToday(tomorrow)
        assertEquals(3, model.state.value.archivedCount)
    }

    // --- Действия на экране поездки ---

    @Test
    fun menuDependsOnDatesAndMark() = runTest(dispatcher) {
        val env = offline(
            trip("active", today), trip("put", today, archived = true),
            trip("over", yesterday), trip("put-over", yesterday, archived = true),
        )
        suspend fun menu(id: String) = env.screen(id).await { it.trip != null }.let { it.canArchive to it.canUnarchive }
        assertEquals(true to false, menu("active"))
        assertEquals(false to true, menu("put"))
        assertEquals(false to false, menu("over"))
        assertEquals(false to false, menu("put-over"))
    }

    @Test
    fun guestArchivesAndReturnsWithoutNetwork() = runTest(dispatcher) {
        val env = offline(trip())
        val model = env.screen()
        model.await { it.canArchive }

        model.archive()
        // Экран закрывается только после записи.
        model.await { it.archived }
        assertEquals(emptyList<String>() to listOf("t"), env.active() to env.archive())
        assertTrue(env.store.hasDirty())

        model.await { it.canUnarchive }
        model.unarchive()
        model.await { it.canArchive && it.message != null }
        assertEquals(listOf("t") to emptyList<String>(), env.active() to env.archive())
        assertEquals(false, env.store.trip("t")?.archived)
        assertTrue(env.calls.none { it.first == "POST /sync" })
    }

    @Test
    fun repeatedArchivingWritesNothing() = runTest {
        val env = offline(trip("put", archived = true), trip("active"))
        env.trips.setArchived("put", true)
        env.trips.setArchived("active", false)
        env.trips.setArchived("missing", true)
        assertFalse(env.store.hasDirty())
    }

    @Test
    fun editingKeepsTheMark() = runTest {
        val env = offline(trip("put", archived = true), trip("returned", archived = false), trip("unknown"))
        for ((id, mark) in listOf("put" to true, "returned" to false, "unknown" to null)) {
            env.trips.saveTrip(id, "Новое название", null, today, tomorrow.plus(5, DateTimeUnit.DAY))
            assertEquals("Новое название" to mark, env.store.trip(id)!!.run { title to archived })
        }
    }

    @Test
    fun movingFinishedTripForwardReturnsIt() = runTest(dispatcher) {
        val env = offline(trip("over", yesterday))
        val model = TripEditViewModel("over", env.trips, today).tracked()
        model.await { it.ready }
        model.edit { copy(startDate = tomorrow, endDate = tomorrow) }
        assertTrue(model.state.value.canSave)
        model.save()
        model.await { it.savedTripId != null }
        assertEquals(listOf("over"), env.active())
    }

    @Test
    fun archivedTripIsDeletedLikeAnyOther() = runTest(dispatcher) {
        val env = offline(trip("put", archived = true), trip("over", yesterday))
        for (id in listOf("put", "over")) {
            val model = env.screen(id)
            model.await { it.trip != null }
            model.delete()
            model.await { it.missing }
        }
        assertTrue(env.trips.observeTrips().first().isEmpty())
    }

    // --- Где архивных поездок нет ---

    @Test
    fun placeIsOfferedOnlyToActiveTrips() = runTest(dispatcher) {
        val env = offline(trip("over", yesterday), trip("last", today), trip("put", archived = true))
        val model = PlaceViewModel("place", env.catalog, env.trips, today).tracked()
        val state = model.await { it.trips.isNotEmpty() }
        assertEquals(listOf("last"), state.openTrips.map { it.id })
        // Цвет города архивной поездки страница места по-прежнему знает.
        assertEquals(3, state.trips.size)
        model.setToday(tomorrow)
        assertTrue(model.state.value.openTrips.isEmpty())
    }

    @Test
    fun catalogForgetsCitiesOfArchivedTrips() = runTest(dispatcher) {
        val env = offline(trip("over", yesterday), trip("last", today), trip("put", archived = true))
        val model = CatalogViewModel(env.catalog, env.trips, scope = CatalogCities.OfUser, today = today).tracked()
        assertEquals("Город last", model.await { it.city != null }.city?.name)
        assertEquals(listOf("Город last"), model.state.value.cities.map { it.name })

        model.setToday(tomorrow)
        runCurrent()
        assertNull(model.await { it.cities.isEmpty() }.city)
    }

    @Test
    fun savedMapsOfArchivedTripsStay() = runTest {
        // Карту стирает подписка на этот список: поездки, которой в нём нет, больше не существует.
        val env = offline(trip("over", yesterday), trip("active"))
        env.trips.setArchived("active", true)
        assertEquals(setOf("over", "active"), env.trips.observeTrips().first().map { it.trip.id }.toSet())
    }

    // --- Обмен с сервером ---

    @Test
    fun unknownMarkIsNeverSentAsNull() = runTest {
        for ((mark, sent) in listOf(null to null, true to JsonPrimitive(true), false to JsonPrimitive(false))) {
            val env = server { it.trips }
            env.store.upsert(trip(archived = mark), dirty = true)
            assertTrue(env.sync.syncNow())
            val row = AppJson.parseToJsonElement(env.bodies("POST /sync").single())
                .jsonObject.getValue("trips").jsonArray.single().jsonObject
            // Пришедший null сервер отклоняет вместе со всей поездкой.
            assertEquals(mark != null, "archived" in row, "archived=$mark")
            assertEquals(sent, row["archived"])
            assertEquals(mark ?: false, env.store.trip("t")?.archived)
        }
    }

    @Test
    fun oldServerDoesNotTakeTheTripOutOfTheArchive() = runTest {
        for ((modern, expected) in listOf(false to true, true to false)) {
            val env = server(modern) { listOf(trip(stamp = farFuture)) }
            env.store.upsert(trip(archived = true), dirty = true)
            assertTrue(env.sync.syncNow())
            assertEquals(expected, env.store.trip("t")?.archived, "modern=$modern")
        }
    }

    /** База версии 2, наполненная старой сборкой и обновлённая. */
    private fun upgraded(vararg rows: String): SqlDriver {
        val file = File.createTempFile("planner", ".db").apply { deleteOnExit() }
        File("src/commonMain/sqldelight/databases/2.db").copyTo(file, overwrite = true)
        return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}").also { driver ->
            rows.forEach { driver.execute(null, it, 0) }
            AppDatabase.Schema.migrate(driver, 2, AppDatabase.Schema.version)
        }
    }

    private fun oldRow(id: String, dirty: Int) =
        "INSERT INTO trip VALUES ('$id', '$id', NULL, '2027-05-01', '2027-05-11', NULL, '$early', NULL, $dirty, NULL, NULL)"

    @Test
    fun archiveSkippedByTheOldBuildIsVisibleAfterUpgrade() = runTest {
        val driver = upgraded(oldRow("put", 0), oldRow("edited", 1), "INSERT INTO kv VALUES ('sync_cursor', '42')")
        // Об архиве сервер уже сообщал: после курсора ничего нового нет.
        val env = server(driver = driver) { request ->
            if (request.cursor == 0L) {
                listOf(trip("put", archived = true), trip("edited", archived = true).copy(title = "Прежнее название"))
            } else {
                request.trips
            }
        }
        assertEquals(setOf("put", "edited"), env.active().toSet())

        assertTrue(env.sync.syncNow())

        assertEquals(setOf("put", "edited"), env.archive().toSet())
        // Неотправленная правка не затёрта: она ушла на сервер.
        val sent = env.bodies("POST /sync").map { AppJson.decodeFromString(SyncRequest.serializer(), it) }
        assertEquals(listOf(0L, 42L), sent.map { it.cursor })
        assertEquals(listOf("edited" to "edited"), sent.last().trips.map { it.id to it.title })
        assertEquals("edited", env.store.trip("edited")?.title)
        assertFalse(env.store.mayHaveUnsent())

        env.sync.syncNow()
        assertEquals(3, env.bodies("POST /sync").size)
    }

    @Test
    fun guestTripsAreUntouchedByTheUpgrade() = runTest {
        val env = Env(driver = upgraded(oldRow("a", 1), oldRow("b", 1))) { _, _ -> null }
        assertFalse(env.store.needsReview)
        assertEquals(setOf("a" to early, "b" to early), env.store.dirtyTrips(10).map { it.id to it.updatedAt }.toSet())
        env.sync.syncNow()
        assertTrue(env.calls.isEmpty())
        assertEquals(2, env.active().size)
    }

    @Test
    fun reviewAfterUpgradeLearnsOnlyUnknownMarks() = runTest {
        val env = server { request ->
            if (request.cursor == 0L) listOf(trip("unknown", archived = true), trip("known", archived = true)) else emptyList()
        }
        env.store.putValue("sync_cursor", "5")
        env.store.putValue("refetch_trips", "1")
        env.store.upsert(trip("unknown"), dirty = false)
        env.store.upsert(trip("known", archived = false), dirty = false)
        assertTrue(env.sync.syncNow())
        assertEquals(listOf(true, false), listOf("unknown", "known").map { env.store.trip(it)?.archived })
    }
}
