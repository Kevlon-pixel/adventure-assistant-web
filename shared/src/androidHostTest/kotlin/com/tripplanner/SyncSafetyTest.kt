package com.tripplanner

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.EditsRejectedException
import com.tripplanner.data.LOCAL_PHOTO_PREFIX
import com.tripplanner.data.LocalStore
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.PushRepository
import com.tripplanner.data.RowKind
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.data.createHttpClient
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.SyncRejection
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.TokenPair
import com.tripplanner.model.Trip
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import com.tripplanner.model.User
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** Правки и фотографии не теряются: отказы сервера, выход, фото при правке, повторные попытки. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncSafetyTest {
    private class MemoryPhotoStore : PhotoStore {
        val files = mutableMapOf<String, ByteArray>()
        var deleteFails = false
        var deleteCancelled = false
        private var counter = 0

        override suspend fun save(bytes: ByteArray): String =
            "$LOCAL_PHOTO_PREFIX${++counter}.jpg".also { files[it] = bytes }

        override suspend fun read(ref: String): ByteArray? = files[ref]

        override suspend fun delete(ref: String) {
            if (deleteCancelled) throw CancellationException("closed")
            if (deleteFails) throw IOException("busy")
            files.remove(ref)
        }

        override suspend fun clear() = files.clear()

        override fun displayUrl(ref: String): String = "memory://$ref"
    }

    private class TestClock : Clock {
        var time = Instant.parse("2027-05-01T10:00:00Z")

        override fun now(): Instant = time
    }

    /**
     * Слой данных вошедшего пользователя. [server] отвечает на синхронизацию: null — нет сети,
     * число — код ошибки.
     *
     * @param scope область фоновой синхронизации; по умолчанию отменена — обмен запускает тест
     */
    private class Env(
        scope: CoroutineScope = CoroutineScope(Job().apply { cancel() }),
        dispatcher: CoroutineDispatcher? = null,
        private val server: suspend (SyncRequest) -> Any?,
    ) {
        val requests = mutableListOf<SyncRequest>()
        val calls = mutableListOf<String>()
        var uploads = 0
        var uploadStatus = HttpStatusCode.Created
        val clock = TestClock()
        val photos = MemoryPhotoStore()
        val store = LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) })
        private val settings = MapSettings()
        val session = SessionStore(settings).apply {
            serverUrl = "http://test"
            saveTokens(TokenPair("access", "refresh"))
            saveUser(User("user-1", "a@example.com", "Анна", "user"))
            dataOwnerId = "user-1"
        }
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine(
            MockEngineConfig().apply {
                if (dispatcher != null) this.dispatcher = dispatcher
                addHandler { request ->
                    val path = request.url.encodedPath.removePrefix("/api/v1")
                    calls += "${request.method.value} $path"
                    when (path) {
                        "/uploads/images" ->
                            respond("""{"url":"/media/photo-${++uploads}.jpg"}""", uploadStatus, json)
                        "/sync" -> {
                            val sent = AppJson.decodeFromString(SyncRequest.serializer(), request.body.toByteArray().decodeToString())
                            requests += sent
                            when (val answer = server(sent)) {
                                is SyncResponse ->
                                    respond(AppJson.encodeToString(SyncResponse.serializer(), answer), HttpStatusCode.OK, json)
                                is Int -> respond("{}", HttpStatusCode.fromValue(answer), json)
                                else -> throw IOException("offline")
                            }
                        }
                        else -> respond("", HttpStatusCode.NoContent)
                    }
                }
            },
        )
        private val api = Api(session, createHttpClient(engine))
        val sync = SyncManager(store, api, session, photos, scope, clock)
        val trips = TripRepository(store, sync)
        val auth = AuthRepository(session, api, store, sync, photos, PushRepository(api, session, settings))

        suspend fun note(tripId: String): TripNote = trips.observeNotes(tripId).first().single()
    }

    private val start = LocalDate(2027, 5, 1)
    private val jpeg = byteArrayOf(1, 2, 3)
    private val museum = Place(
        id = "place-1", name = "Музей янтаря", category = "museum", lat = 54.722, lon = 20.5226,
        visitDurationMin = 90, popularity = 0.8,
    )

    private fun accept(request: SyncRequest) =
        SyncResponse(10, request.trips, request.items, request.notes, emptyList(), emptyList())

    /** Сервер по контракту: слишком длинное название — invalid, пункты и заметки такой поездки — parent_rejected. */
    private fun validating(request: SyncRequest): SyncResponse {
        val bad = request.trips.filter { it.title.length > 200 }.map { it.id }.toSet()
        return SyncResponse(
            10,
            request.trips.filter { it.id !in bad },
            request.items.filter { it.tripId !in bad },
            request.notes.filter { it.tripId !in bad },
            emptyList(),
            bad.map { SyncRejection("trip", it, "invalid") } +
                request.items.filter { it.tripId in bad }.map { SyncRejection("item", it.id, "parent_rejected") } +
                request.notes.filter { it.tripId in bad }.map { SyncRejection("note", it.id, "parent_rejected") },
        )
    }

    // --- Отказы сервера ---

    @Test
    fun rejectedTripKeepsItsEditsAndDoesNotBlockOthers() = runTest {
        val env = Env(server = ::validating)
        val bad = env.trips.saveTrip(null, "я".repeat(201), null, start, start)
        env.trips.addPlace(bad, museum, 0)
        env.trips.saveNote(null, bad, "Заметка")
        val good = env.trips.saveTrip(null, "Калининград", null, start, start)

        assertTrue(env.sync.syncNow())

        // Повторять нечего: остались только отклонённые строки.
        assertEquals(1, env.requests.size)
        assertNull(env.store.pendingStamp(RowKind.Trip, good))
        assertNotNull(env.store.pendingStamp(RowKind.Trip, bad))
        assertEquals(listOf(1, 1), listOf(env.store.dirtyItems(10).size, env.store.dirtyNotes(10).size))
        assertIs<EditsRejectedException>(env.sync.state.value.error)

        // Название исправили — поездка уходит вместе со всем содержимым, сообщение пропадает.
        env.trips.saveTrip(bad, "Светлогорск", null, start, start)
        assertTrue(env.sync.syncNow())
        assertFalse(env.store.hasDirty())
        assertNull(env.sync.state.value.error)
        assertEquals(1, env.requests.last().items.size)
    }

    @Test
    fun rejectedRowDeletedLocallyIsErased() = runTest {
        val env = Env(server = ::validating)
        val bad = env.trips.saveTrip(null, "я".repeat(201), null, start, start)
        env.trips.saveNote(null, bad, "Заметка")
        env.trips.deleteTrip(bad)

        env.sync.syncNow()

        assertNull(env.store.trip(bad))
        assertFalse(env.store.hasDirty())
        assertNull(env.sync.state.value.error)
    }

    @Test
    fun serverVersionDoesNotReplaceRejectedEdit() = runTest {
        // Поездку поменяли и на другом устройстве: её версия приходит вместе с отказом.
        val env = Env { request ->
            validating(request).copy(trips = request.trips.map { it.copy(title = "С сервера", updatedAt = "2020-01-01T00:00:00Z") })
        }
        val id = env.trips.saveTrip(null, "я".repeat(201), null, start, start)

        env.sync.syncNow()

        assertEquals("я".repeat(201), env.store.trip(id)?.title)
        assertNotNull(env.store.pendingStamp(RowKind.Trip, id))
    }

    @Test
    fun fullBatchesAreSentAndRejectedRowsDoNotOccupyThem() = runTest {
        val known = mutableSetOf<String>()
        val env = Env { request ->
            known += request.trips.filter { it.title.length <= 200 }.map { it.id }
            val answer = validating(request)
            // Пункт поездки, которой сервер не знает, он отклоняет как чужой.
            val alien = answer.items.filter { it.tripId !in known }
            answer.copy(
                items = answer.items - alien.toSet(),
                rejected = answer.rejected + alien.map { SyncRejection("item", it.id, "forbidden") },
            )
        }
        env.store.transaction {
            repeat(900) { i ->
                // Первые четыреста — ровно одна полная пачка отклонённых.
                val title = if (i < 400) "я".repeat(201) else "Поездка $i"
                env.store.upsert(Trip("trip-$i", title, startDate = start, endDate = start, updatedAt = "t"), dirty = true)
            }
            // Пункты последних поездок не должны уйти раньше самих поездок.
            repeat(10) { i ->
                env.store.upsert(TripItem("item-$i", "trip-${899 - i}", "place-1", dayIndex = 0, position = 0, updatedAt = "t"), dirty = true)
            }
        }

        assertTrue(env.sync.syncNow())

        assertEquals(listOf(400, 400, 100), env.requests.map { it.trips.size })
        assertEquals(400, env.store.dirtyTrips(1000).size)
        assertEquals(10, env.requests.last().items.size)
        assertTrue(env.store.dirtyItems(10).isEmpty())
    }

    /** Сервер, который не принимает живые пункты: места больше нет в каталоге. Удаление принимает. */
    private fun withoutPlaces(reason: String): (SyncRequest) -> SyncResponse = { request ->
        val (removed, alive) = request.items.partition { it.deletedAt != null }
        accept(request).copy(items = removed, rejected = alive.map { SyncRejection("item", it.id, reason) })
    }

    @Test
    fun anyRejectionReasonKeepsTheEditAndHoldsLogout() = runTest {
        for (reason in listOf("place_not_found", "forbidden", "item_not_found", "something_new")) {
            val env = Env(server = withoutPlaces(reason))
            val tripId = env.trips.saveTrip(null, "Калининград", null, start, start)
            env.trips.addPlace(tripId, museum, 0)

            assertTrue(env.sync.syncNow())
            assertEquals(1, env.requests.size, reason)
            assertEquals(1, env.store.dirtyItems(10).size, reason)
            assertIs<EditsRejectedException>(env.sync.state.value.error, reason)
            assertFalse(env.auth.logout(), reason)
            assertFalse(env.auth.switchServer("http://other"), reason)
            val itemId = env.trips.observeItems(tripId).first().single().item.id

            // Пункт удалили — сообщение пропало, и выйти можно без вопросов.
            env.trips.removeItem(itemId)
            assertTrue(env.sync.syncNow())
            assertNull(env.sync.state.value.error, reason)
            assertNull(env.store.item(itemId), reason)
            assertTrue(env.auth.logout(), reason)
        }
    }

    @Test
    fun deletedRowRejectedForAnyReasonIsErased() = runTest {
        val env = Env { request ->
            accept(request).copy(items = emptyList(), rejected = request.items.map { SyncRejection("item", it.id, "forbidden") })
        }
        val tripId = env.trips.saveTrip(null, "Калининград", null, start, start)
        env.trips.addPlace(tripId, museum, 0)
        env.trips.removeItem(env.trips.observeItems(tripId).first().single().item.id)

        env.sync.syncNow()

        assertFalse(env.store.hasDirty())
        assertNull(env.sync.state.value.error)
    }

    @Test
    fun rejectedItemGoesAwayWithItsTrip() = runTest {
        val env = Env(server = withoutPlaces("place_not_found"))
        val tripId = env.trips.saveTrip(null, "Калининград", null, start, start)
        env.trips.addPlace(tripId, museum, 0)
        env.sync.syncNow()

        env.trips.deleteTrip(tripId)
        env.sync.syncNow()

        assertFalse(env.store.hasDirty())
        assertNull(env.sync.state.value.error)
    }

    /**
     * Пункт отклоняют, а поездку пользователь удаляет, пока запрос в пути. [decide] — что сервер
     * отвечает на удаление поездки. Возвращает слой данных и id поездки.
     */
    private suspend fun deleteTripWhileItemIsRejected(decide: (Trip) -> Trip): Pair<Env, String> {
        lateinit var env: Env
        var tripId = ""
        env = Env { request ->
            if (env.requests.size == 2) env.trips.deleteTrip(tripId)
            val answer = if (env.requests.size == 1) accept(request) else withoutPlaces("place_not_found")(request)
            answer.copy(trips = request.trips.map { if (it.deletedAt != null) decide(it) else it })
        }
        tripId = env.trips.saveTrip(null, "Калининград", null, start, start)
        env.trips.addPlace(tripId, museum, 0)
        env.sync.syncNow()
        // Пункт уже есть на сервере; его правку сервер не примет.
        env.trips.setItemSchedule(env.trips.observeItems(tripId).first().single().item.id, null, 45)
        assertTrue(env.sync.syncNow())
        return env to tripId
    }

    @Test
    fun rejectedItemSurvivesWhenServerKeepsItsTrip() = runTest {
        // На другом устройстве поездку правили позже удаления — она остаётся.
        val (env, tripId) = deleteTripWhileItemIsRejected {
            it.copy(title = "Правка с B", deletedAt = null, updatedAt = "2099-01-01T00:00:00Z")
        }

        assertEquals("Правка с B", env.trips.observeTrip(tripId).first()?.title)
        assertEquals(45, env.trips.observeItems(tripId).first().single().item.durationMin)
        assertIs<EditsRejectedException>(env.sync.state.value.error)
        assertEquals(3, env.requests.size)
    }

    @Test
    fun rejectedItemLeavesNoTraceWhenItsTripIsDeleted() = runTest {
        val (env, tripId) = deleteTripWhileItemIsRejected { it }

        assertNull(env.store.trip(tripId))
        assertFalse(env.store.hasDirty())
        assertNull(env.sync.state.value.error)
        assertEquals(3, env.requests.size)
        assertTrue(env.auth.logout())
    }

    private fun Env.addItems(tripId: String, count: Int) = store.transaction {
        repeat(count) { i ->
            store.upsert(TripItem("item-$i", tripId, "place-1", dayIndex = 0, position = i, updatedAt = "t"), dirty = true)
        }
    }

    @Test
    fun contentOfTripUnknownToServerIsNotSentWithoutIt() = runTest {
        val env = Env(server = ::validating)
        env.addItems(env.trips.saveTrip(null, "я".repeat(201), null, start, start), 401)

        assertTrue(env.sync.syncNow())

        // Последний пункт в пачку не поместился: без поездки отправлять его незачем.
        assertEquals(listOf(400), env.requests.map { it.items.size })
        assertEquals(401, env.store.dirtyItems(1000).size)
    }

    @Test
    fun contentOfTripKnownToServerIsSentDespiteItsRejectedEdit() = runTest {
        // Поездка на сервере есть: он отклоняет только её правку, а пункты принимает.
        val env = Env { request ->
            accept(request).copy(trips = emptyList(), rejected = request.trips.map { SyncRejection("trip", it.id, "invalid") })
        }
        val tripId = env.trips.saveTrip(null, "я".repeat(201), null, start, start)
        env.addItems(tripId, 900)

        assertTrue(env.sync.syncNow())

        assertEquals(listOf(400, 400, 100), env.requests.map { it.items.size })
        assertEquals(listOf(1, 0, 0), env.requests.map { it.trips.size })
        assertTrue(env.store.dirtyItems(1).isEmpty())
        assertNotNull(env.store.pendingStamp(RowKind.Trip, tripId))
    }

    @Test
    fun serverVersionDoesNotReplaceItemWithMissingPlace() = runTest {
        val env = Env { request ->
            withoutPlaces("place_not_found")(request).copy(items = request.items.map { it.copy(dayIndex = 5, updatedAt = "2020-01-01T00:00:00Z") })
        }
        val tripId = env.trips.saveTrip(null, "Калининград", null, start, start)
        env.trips.addPlace(tripId, museum, 0)

        env.sync.syncNow()

        assertEquals(0, env.store.dirtyItems(10).single().dayIndex)
    }

    // --- Выход ---

    @Test
    fun logoutWithUnsentEditsAsksFirst() = runTest {
        val env = Env { null }
        val tripId = env.trips.saveTrip(null, "Калининград", null, start, start)
        env.trips.saveNote(null, tripId, "С фото", listOf(env.photos.save(jpeg)))

        assertFalse(env.auth.logout())
        assertFalse(env.auth.switchServer("http://other"))

        // Без согласия не тронуто ничего.
        assertEquals("user-1", env.session.user.value?.id)
        assertEquals("http://test", env.session.serverUrl)
        assertNotNull(env.store.trip(tripId))
        assertEquals(1, env.photos.files.size)
        assertTrue("POST /auth/logout" !in env.calls)

        assertTrue(env.auth.logout(discardUnsent = true))
        assertNull(env.session.user.value)
        assertNull(env.store.trip(tripId))
        assertTrue(env.photos.files.isEmpty())
        assertTrue("POST /auth/logout" in env.calls)
    }

    @Test
    fun rejectedEditsAlsoHoldLogout() = runTest {
        val env = Env(server = ::validating)
        env.trips.saveTrip(null, "я".repeat(201), null, start, start)

        assertFalse(env.auth.logout())
        assertNotNull(env.session.user.value)
    }

    @Test
    fun sessionExpiredDuringLogoutDoesNotEraseEdits() = runTest {
        val env = Env { 401 }
        val tripId = env.trips.saveTrip(null, "Калининград", null, start, start)

        assertFalse(env.auth.logout())

        assertNotNull(env.store.trip(tripId))
        assertEquals("user-1", env.session.dataOwnerId)
    }

    @Test
    fun wipeWaitsForRunningSync() = runTest {
        val release = CompletableDeferred<Unit>()
        val env = Env(dispatcher = StandardTestDispatcher(testScheduler)) { request ->
            release.await()
            accept(request)
        }
        val tripId = env.trips.saveTrip(null, "Калининград", null, start, start)
        val running = async { env.sync.syncNow() }
        runCurrent()
        assertEquals(1, env.requests.size)

        val logout = async { env.auth.logout(discardUnsent = true) }
        runCurrent()
        assertNotNull(env.store.trip(tripId))

        release.complete(Unit)
        assertTrue(running.await())
        assertTrue(logout.await())
        // Ответ, пришедший до стирания, поездку на устройство не вернул.
        assertNull(env.store.trip(tripId))
        assertNull(env.store.value("sync_cursor"))
    }

    // --- Фотографии ---

    @Test
    fun photoUploadedWhileNoteIsEditedSurvivesTheSave() = runTest {
        val env = Env(server = ::accept)
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        val kept = env.photos.save(jpeg)
        val removed = env.photos.save(jpeg)
        env.trips.saveNote(null, tripId, "Закат", listOf(kept, removed))
        // Окно правки открыто с локальными ссылками, а синхронизация их тем временем заменила.
        val opened = env.note(tripId)
        env.sync.syncNow()
        assertEquals(listOf("/media/photo-1.jpg", "/media/photo-2.jpg"), env.note(tripId).photos)

        env.trips.saveNote(opened.id, tripId, "Закат на косе", opened.photos - removed)
        env.sync.syncNow()

        assertEquals("Закат на косе", env.note(tripId).text)
        assertEquals(listOf("/media/photo-1.jpg"), env.note(tripId).photos)
        assertEquals(listOf("/media/photo-1.jpg"), env.requests.last().notes.single().photos)
        assertEquals(2, env.uploads)
    }

    @Test
    fun uploadDoesNotChangeEditTime() = runTest {
        val env = Env(server = ::accept)
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.saveNote(null, tripId, "Закат", listOf(env.photos.save(jpeg)))
        val edited = env.note(tripId).updatedAt

        env.sync.syncNow()

        assertEquals(edited, env.requests.single().notes.single().updatedAt)
    }

    @Test
    fun editMadeWhilePhotoNoteIsSentIsNotLost() = runTest {
        lateinit var env: Env
        var tripId = ""
        env = Env { request ->
            if (env.requests.size == 1) {
                val note = env.note(tripId)
                env.trips.saveNote(note.id, tripId, "Правка в пути", note.photos)
            }
            accept(request)
        }
        tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.saveNote(null, tripId, "Закат", listOf(env.photos.save(jpeg)))

        env.sync.syncNow()

        assertEquals("Правка в пути", env.note(tripId).text)
        assertEquals("Правка в пути", env.requests.last().notes.single().text)
        assertEquals(listOf("/media/photo-1.jpg"), env.note(tripId).photos)
        assertEquals(1, env.uploads)
        assertFalse(env.store.hasDirty())
    }

    @Test
    fun photoFileIsKeptUntilNoteIsAcceptedAndUploadedAgainWhenStale() = runTest {
        var online = false
        val env = Env { request -> if (online) accept(request) else null }
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.saveNote(null, tripId, "Закат", listOf(env.photos.save(jpeg)))

        // Фото загрузилось, а сама заметка не дошла: файл остаётся на устройстве.
        assertFalse(env.sync.syncNow())
        assertEquals(1, env.uploads)
        assertEquals(1, env.photos.files.size)

        // Скорый повтор фото заново не загружает.
        env.clock.time += 1.hours
        assertFalse(env.sync.syncNow())
        assertEquals(1, env.uploads)

        // Через сутки сервер такое фото уже стёр — нужна новая загрузка.
        env.clock.time += 24.hours
        online = true
        assertTrue(env.sync.syncNow())
        assertEquals(2, env.uploads)
        assertEquals(listOf("/media/photo-2.jpg"), env.note(tripId).photos)
        assertTrue(env.photos.files.isEmpty())
    }

    @Test
    fun failedFileRemovalIsRepeatedLater() = runTest {
        val env = Env(server = ::accept)
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.saveNote(null, tripId, "Закат", listOf(env.photos.save(jpeg)))
        env.photos.deleteFails = true

        // Обмен удался, хотя файл стереть не вышло.
        assertTrue(env.sync.syncNow())
        assertNull(env.sync.state.value.error)
        assertEquals(1, env.photos.files.size)

        env.photos.deleteFails = false
        assertTrue(env.sync.syncNow())
        assertTrue(env.photos.files.isEmpty())
        assertEquals(1, env.uploads)
    }

    @Test
    fun filesOfRemovedPhotosAreErasedLaterEvenForGuest() = runTest {
        val env = Env(server = ::accept)
        env.session.clear()
        env.session.dataOwnerId = null
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        val photos = List(4) { env.photos.save(jpeg) }
        env.trips.saveNote(null, tripId, "Закат", photos.take(2))
        env.photos.deleteFails = true

        // Файлы заняты, но сами правки удаются: убрать снимок, заметку, поездку и черновик.
        val note = env.note(tripId)
        env.trips.saveNote(note.id, tripId, "Закат", photos.take(1))
        env.trips.deleteNote(note.id)
        env.trips.saveNote(null, tripId, "Рассвет", listOf(photos[2]))
        env.trips.deleteTrip(tripId)
        env.trips.discardPhotos(listOf(photos[3]))
        assertEquals(4, env.photos.files.size)

        env.photos.deleteFails = false
        env.sync.syncNow()
        assertTrue(env.photos.files.isEmpty())
    }

    @Test
    fun droppingUnacceptablePhotoDoesNotChangeEditTime() = runTest {
        val env = Env(server = ::accept).apply { uploadStatus = HttpStatusCode.UnsupportedMediaType }
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.saveNote(null, tripId, "Закат", listOf(env.photos.save(jpeg)))
        val edited = env.note(tripId).updatedAt

        env.sync.syncNow()

        val sent = env.requests.single().notes.single()
        assertTrue(sent.photos.isEmpty())
        assertEquals(edited, sent.updatedAt)
        assertTrue(env.photos.files.isEmpty())
    }

    @Test
    fun rejectedNoteKeepsItsPhoto() = runTest {
        val env = Env(server = ::validating)
        val tripId = env.trips.saveTrip(null, "я".repeat(201), null, start, start)
        val photo = env.photos.save(jpeg)
        env.trips.saveNote(null, tripId, "Закат", listOf(photo))

        env.sync.syncNow()

        assertEquals(listOf(photo), env.note(tripId).photos)
        assertEquals(setOf(photo), env.photos.files.keys)
    }

    // --- Автоматическая отправка ---

    @Test
    fun temporaryFailureIsRetriedWithGrowingPause() = runTest {
        var answer: Any? = 503
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler)) { request -> if (answer == true) accept(request) else answer }
        env.store.upsert(Trip("trip-1", "Поездка", startDate = start, endDate = start, updatedAt = "t"), dirty = true)

        env.sync.requestSync()
        advanceTimeBy(1.seconds)
        assertEquals(1, env.requests.size)
        advanceTimeBy(6.seconds)
        assertEquals(2, env.requests.size)
        // Следующая пауза длиннее.
        answer = 429
        advanceTimeBy(6.seconds)
        assertEquals(2, env.requests.size)
        answer = true
        advanceTimeBy(6.seconds)
        assertEquals(3, env.requests.size)
        assertFalse(env.store.hasDirty())

        // Всё отправлено — больше запросов нет, в том числе при возврате на экран.
        env.sync.syncPending()
        advanceTimeBy(60.minutes)
        assertEquals(3, env.requests.size)
    }

    @Test
    fun cancelledManualSyncKeepsTheRetry() = runTest {
        var answer: suspend (SyncRequest) -> Any? = { 503 }
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler)) { request -> answer(request) }
        env.store.upsert(Trip("trip-1", "Поездка", startDate = start, endDate = start, updatedAt = "t"), dirty = true)
        env.sync.requestSync()
        advanceTimeBy(1.seconds)
        assertEquals(1, env.requests.size)

        // Пользователь обновил список и ушёл с экрана, не дождавшись ответа.
        answer = { CompletableDeferred<Unit>().await() }
        val manual = async { env.sync.syncNow() }
        runCurrent()
        assertEquals(2, env.requests.size)
        manual.cancel()
        runCurrent()
        assertTrue(manual.isCancelled)
        assertFalse(env.sync.state.value.running)

        answer = ::accept
        advanceTimeBy(1.minutes)
        assertEquals(3, env.requests.size)
        assertFalse(env.store.hasDirty())
    }

    /** Обмен отменяют, пока он ждёт ответа; [before] выполняется прямо перед отменой. */
    private suspend fun TestScope.cancelManualSync(env: Env, before: () -> Unit = {}) {
        val manual = async { env.sync.syncNow() }
        runCurrent()
        assertEquals(1, env.requests.size)
        before()
        manual.cancel()
        assertFailsWith<CancellationException> { manual.await() }
        runCurrent()
        assertFalse(env.sync.state.value.running)
    }

    @Test
    fun cancelledSyncIsNotRepeatedWithoutUnsentEdits() = runTest {
        var answer: suspend (SyncRequest) -> Any? = { CompletableDeferred<Unit>().await() }
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler)) { request -> answer(request) }

        cancelManualSync(env)

        answer = ::accept
        advanceTimeBy(60.minutes)
        assertEquals(1, env.requests.size)
    }

    @Test
    fun cancelledSyncIsNotRepeatedForGuest() = runTest {
        var answer: suspend (SyncRequest) -> Any? = { CompletableDeferred<Unit>().await() }
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler)) { request -> answer(request) }
        env.store.upsert(Trip("trip-1", "Поездка", startDate = start, endDate = start, updatedAt = "t"), dirty = true)

        cancelManualSync(env) { env.session.clear() }

        // Повтор, назначенный гостю, выдал бы себя запросом сразу после нового входа.
        env.session.saveTokens(TokenPair("access", "refresh"))
        env.session.saveUser(User("user-1", "a@example.com", "Анна", "user"))
        answer = ::accept
        advanceTimeBy(60.minutes)
        assertEquals(1, env.requests.size)
    }

    @Test
    fun cancellationWhileErasingFilesIsNotSwallowed() = runTest {
        val env = Env(server = ::accept)
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.saveNote(null, tripId, "Закат", listOf(env.photos.save(jpeg)))
        env.photos.deleteCancelled = true

        assertFailsWith<CancellationException> { env.sync.syncNow() }

        assertFalse(env.sync.state.value.running)
        // Обмен уже состоялся, файл сотрётся в следующий раз.
        env.photos.deleteCancelled = false
        assertTrue(env.sync.syncNow())
        assertTrue(env.photos.files.isEmpty())
    }

    @Test
    fun permanentFailureIsNotRetried() = runTest {
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler)) { 400 }
        env.store.upsert(Trip("trip-1", "Поездка", startDate = start, endDate = start, updatedAt = "t"), dirty = true)

        env.sync.requestSync()
        advanceTimeBy(60.minutes)

        assertEquals(1, env.requests.size)
    }

    @Test
    fun returnToAppSendsOnlyWhatCanBeSent() = runTest {
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler), ::validating)
        env.store.upsert(Trip("trip-1", "Поездка", startDate = start, endDate = start, updatedAt = "t"), dirty = true)

        env.sync.syncPending()
        advanceTimeBy(2.seconds)
        assertEquals(1, env.requests.size)

        // Отклонённая строка сама по себе повода для запроса не даёт.
        env.store.upsert(Trip("trip-2", "я".repeat(201), startDate = start, endDate = start, updatedAt = "t"), dirty = true)
        env.sync.syncPending()
        advanceTimeBy(2.seconds)
        assertEquals(2, env.requests.size)
        env.sync.syncPending()
        advanceTimeBy(60.minutes)
        assertEquals(2, env.requests.size)

        // Гость ничего не отправляет.
        env.session.clear()
        env.store.upsert(Trip("trip-3", "Гость", startDate = start, endDate = start, updatedAt = "t"), dirty = true)
        env.sync.syncPending()
        advanceTimeBy(60.minutes)
        assertEquals(2, env.requests.size)
    }

    @Test
    fun reviewAfterUpgradeStartsWhenTheAppReturnsAndRunsOnce() = runTest {
        var answer: Any? = 400
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler)) { if (answer == null) accept(it) else answer }
        env.store.putValue("sync_cursor", "10")
        env.store.putValue("refetch_trips", "1")

        // Постоянный сбой сам не повторяется: один запрос на одно возвращение.
        env.sync.syncPending()
        advanceTimeBy(60.minutes)
        assertEquals(1, env.requests.size)

        answer = null
        env.sync.syncPending()
        env.sync.syncPending()
        advanceTimeBy(60.minutes)
        // Сверка и обычный обмен.
        assertEquals(listOf(0L, 10L), env.requests.drop(1).map { it.cursor })
        assertFalse(env.store.needsReview)

        env.sync.syncPending()
        advanceTimeBy(60.minutes)
        assertEquals(3, env.requests.size)
    }

    @Test
    fun reviewAfterUpgradeIsRetriedWithGrowingPauses() = runTest {
        var online = false
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler)) { if (online) accept(it) else 503 }
        env.store.putValue("sync_cursor", "10")
        env.store.putValue("refetch_trips", "1")

        env.sync.requestSync()
        advanceTimeBy(60.minutes)
        // Паузы от 5 секунд до 5 минут: без роста за час было бы несколько сотен запросов.
        assertTrue(env.requests.size in 10..20, "${env.requests.size}")

        online = true
        advanceTimeBy(6.minutes)
        assertFalse(env.store.needsReview)
        val done = env.requests.size
        advanceTimeBy(60.minutes)
        assertEquals(done, env.requests.size)
    }

    @Test
    fun guestDoesNotReview() = runTest {
        val env = Env(backgroundScope, StandardTestDispatcher(testScheduler), ::accept)
        env.store.putValue("refetch_trips", "1")
        env.session.clear()

        env.sync.syncPending()
        advanceTimeBy(60.minutes)

        assertTrue(env.requests.isEmpty())
    }
}
