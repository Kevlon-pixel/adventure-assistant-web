package com.tripplanner

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.LOCAL_PHOTO_PREFIX
import com.tripplanner.data.LocalStore
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.PlannedTripItem
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.data.createHttpClient
import com.tripplanner.data.RowKind
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.SyncRejection
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.TokenPair
import com.tripplanner.model.Trip
import com.tripplanner.model.TripNote
import com.tripplanner.model.User
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * Слой данных на настоящем SQLite (в памяти) и с сервером-заглушкой:
 * локальные правки поездок и обмен изменениями с сервером.
 */
class DataLayerTest {
    /** Хранилище фотографий в памяти вместо файлов устройства. */
    private class MemoryPhotoStore : PhotoStore {
        val files = mutableMapOf<String, ByteArray>()
        private var counter = 0

        override suspend fun save(bytes: ByteArray): String =
            "$LOCAL_PHOTO_PREFIX${++counter}.jpg".also { files[it] = bytes }

        override suspend fun read(ref: String): ByteArray? = files[ref]

        override suspend fun delete(ref: String) {
            files.remove(ref)
        }

        override suspend fun clear() = files.clear()

        override fun displayUrl(ref: String): String = "memory://$ref"
    }

    /**
     * Собирает слой данных. [server] отвечает на запрос синхронизации (null — ошибка сервера),
     * [upload] — на загрузку фотографии: возвращает код ответа либо бросает исключение,
     * изображая обрыв связи.
     */
    private class Env(
        val upload: () -> HttpStatusCode = { HttpStatusCode.Created },
        server: (SyncRequest) -> SyncResponse?,
    ) {
        val requests = mutableListOf<SyncRequest>()
        val urls = mutableListOf<String>()
        val authHeaders = mutableListOf<String?>()
        var uploads = 0
        val photos = MemoryPhotoStore()
        val store = LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) })
        val session = SessionStore(MapSettings()).apply {
            serverUrl = "http://test"
            saveTokens(TokenPair("access", "refresh"))
            saveUser(User("user-1", "a@example.com", "Анна", "user"))
        }
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine { request ->
            if (request.url.encodedPath.endsWith("/uploads/images")) {
                val status = upload()
                uploads++
                return@MockEngine if (status == HttpStatusCode.Created) {
                    respond("""{"url":"/media/user-1/photo-$uploads.jpg"}""", status, json)
                } else {
                    respond("""{"detail":"rejected"}""", status, json)
                }
            }
            val body = AppJson.decodeFromString(SyncRequest.serializer(), request.body.toByteArray().decodeToString())
            requests += body
            urls += request.url.toString()
            authHeaders += request.headers[HttpHeaders.Authorization]
            val response = server(body)
            if (response == null) {
                respondError(HttpStatusCode.InternalServerError)
            } else {
                respond(AppJson.encodeToString(SyncResponse.serializer(), response), HttpStatusCode.OK, json)
            }
        }

        // Фоновая синхронизация после каждой правки в тестах отключена (область уже отменена):
        // момент обмена с сервером тест выбирает сам, вызывая syncNow().
        val sync = SyncManager(
            store, Api(session, createHttpClient(engine)), session, photos, CoroutineScope(Job().apply { cancel() }),
        )
        val trips = TripRepository(store, sync)
    }

    /** Сервер, который принимает всё присланное и возвращает это же как подтверждение. */
    private fun echoServer(cursor: Long = 10): (SyncRequest) -> SyncResponse = { request ->
        SyncResponse(cursor, request.trips, request.items, request.notes, places = emptyList(), rejected = emptyList())
    }

    private val museum = Place(
        id = "place-1", name = "Музей янтаря", category = "museum", lat = 54.722, lon = 20.5226,
        visitDurationMin = 90, popularity = 0.8,
    )
    private val gate = museum.copy(id = "place-2", name = "Королевские ворота", lat = 54.7216, lon = 20.5357)

    private val start = LocalDate(2027, 5, 1)

    @Test
    fun localEditsAreSentAndConfirmed() = runTest {
        val env = Env(server = echoServer(cursor = 42))
        val tripId = env.trips.saveTrip(null, "  Калининград  ", "", start, LocalDate(2027, 5, 3))
        env.trips.addPlace(tripId, museum, dayIndex = 0)
        env.trips.saveNote(null, tripId, "Купить билеты")

        assertTrue(env.sync.syncNow())

        val sent = env.requests.single()
        assertEquals("http://test/api/v1/sync", env.urls.single())
        assertEquals("Bearer access", env.authHeaders.single())
        assertEquals(0, sent.cursor)
        assertEquals("Калининград", sent.trips.single().title)
        // Пустое описание не отправляется как пустая строка.
        assertNull(sent.trips.single().description)
        assertEquals("place-1", sent.items.single().placeId)
        assertEquals(90, sent.items.single().durationMin)
        assertEquals("Купить билеты", sent.notes.single().text)

        // Подтверждённые строки больше не считаются изменёнными, курсор сохранён.
        assertFalse(env.store.hasDirty())
        assertEquals("42", env.store.value("sync_cursor"))

        // Следующая синхронизация ничего не отправляет и продолжает с сохранённого курсора.
        env.sync.syncNow()
        assertEquals(42, env.requests.last().cursor)
        assertTrue(env.requests.last().trips.isEmpty())
    }

    @Test
    fun serverChangesAndDeletionsAreApplied() = runTest {
        val remote = Trip(
            "trip-r", "С другого устройства",
            startDate = LocalDate(2027, 6, 1), endDate = LocalDate(2027, 6, 2), updatedAt = "t1",
        )
        var response = SyncResponse(5, listOf(remote), emptyList(), emptyList(), listOf(museum), emptyList())
        val env = Env { response }

        env.sync.syncNow()
        assertEquals(listOf("С другого устройства"), env.trips.observeTrips().first().map { it.trip.title })
        // Места из ответа сохраняются для просмотра без сети.
        assertEquals("Музей янтаря", env.store.place("place-1")?.name)

        // Поездку удалили на другом устройстве.
        response = SyncResponse(6, listOf(remote.copy(deletedAt = "t2", updatedAt = "t2")), emptyList(), emptyList(), emptyList(), emptyList())
        env.sync.syncNow()
        assertTrue(env.trips.observeTrips().first().isEmpty())
        assertNull(env.store.trip("trip-r"))
    }

    @Test
    fun serverVersionReplacesStaleLocalEdit() = runTest {
        // Сервер отклоняет правку как устаревшую и возвращает свою версию.
        val env = Env { request ->
            SyncResponse(
                7,
                request.trips.map { it.copy(title = "Версия сервера", updatedAt = "2099-01-01T00:00:00Z") },
                emptyList(), emptyList(), emptyList(), emptyList(),
            )
        }
        val tripId = env.trips.saveTrip(null, "Моя версия", null, start, start)
        env.sync.syncNow()

        assertEquals("Версия сервера", env.store.trip(tripId)?.title)
        // Строка подтверждена сервером: неотправленной правки за ней не числится.
        assertNull(env.store.pendingStamp(RowKind.Trip, tripId))
    }

    @Test
    fun editMadeDuringSyncIsNotLost() = runTest {
        lateinit var env: Env
        var tripId = ""
        var first = true
        env = Env { request ->
            if (first) {
                first = false
                // Пока запрос «в пути», пользователь снова меняет поездку.
                val row = env.store.trip(tripId)!!
                env.store.upsert(row.copy(title = "Правка во время синхронизации", updatedAt = "later"), dirty = true)
            }
            echoServer()(request)
        }
        tripId = env.trips.saveTrip(null, "Исходное название", null, start, start)

        env.sync.syncNow()

        // Ответ сервера со старым названием не затёр свежую правку, и она ушла следующим запросом.
        assertEquals("Правка во время синхронизации", env.store.trip(tripId)?.title)
        assertEquals(
            listOf("Исходное название", "Правка во время синхронизации"),
            env.requests.map { it.trips.single().title },
        )
        assertFalse(env.store.hasDirty())
    }

    @Test
    fun rejectedRowsAreSentOncePerSync() = runTest {
        val env = Env { request ->
            SyncResponse(
                3, request.trips, emptyList(), emptyList(), emptyList(),
                rejected = request.items.map { SyncRejection("item", it.id, "place_not_found") },
            )
        }
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.addPlace(tripId, museum, 0)

        env.sync.syncNow()

        // Внутри одной синхронизации отказ не повторяется, но правка остаётся неотправленной.
        assertEquals(1, env.requests.single().items.size)
        assertEquals(1, env.store.dirtyItems(10).size)

        env.sync.syncNow()
        assertEquals(listOf(1, 1), env.requests.map { it.items.size })
        assertTrue(env.requests.last().trips.isEmpty())
    }

    @Test
    fun failedSyncKeepsChangesAndReportsError() = runTest {
        val env = Env { null }
        env.trips.saveTrip(null, "Поездка", null, start, start)

        assertFalse(env.sync.syncNow())

        assertNotNull(env.sync.state.value.error)
        assertFalse(env.sync.state.value.running)
        assertEquals(1, env.store.dirtyTrips(10).size)
        assertNull(env.store.value("sync_cursor"))
    }

    @Test
    fun itemsCanBeReorderedAndMovedBetweenDays() = runTest {
        val env = Env(server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, LocalDate(2027, 5, 2))
        env.trips.addPlace(tripId, museum, 0)
        env.trips.addPlace(tripId, gate, 0)

        suspend fun order(day: Int) = env.trips.observeItems(tripId).first()
            .filter { it.item.dayIndex == day }.map { it.place?.name }

        assertEquals(listOf("Музей янтаря", "Королевские ворота"), order(0))

        val (museumItem, gateItem) = env.trips.observeItems(tripId).first().map { it.item.id }
        env.trips.swapItems(museumItem, gateItem)
        assertEquals(listOf("Королевские ворота", "Музей янтаря"), order(0))
        // Повторное нажатие относилось к прежнему порядку и ничего не меняет.
        env.trips.swapItems(museumItem, gateItem)
        assertEquals(listOf("Королевские ворота", "Музей янтаря"), order(0))

        env.trips.moveItemToDay(gateItem, 1)
        assertEquals(listOf("Музей янтаря"), order(0))
        assertEquals(listOf("Королевские ворота"), order(1))

        env.trips.removeItem(gateItem)
        assertTrue(order(1).isEmpty())
        assertEquals(1, env.trips.observeTrips().first().single().itemsCount)
    }

    @Test
    fun shorteningTripKeepsItemsOnLastDay() = runTest {
        val env = Env(server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, LocalDate(2027, 5, 3))
        env.trips.addPlace(tripId, museum, 0)
        env.trips.addPlace(tripId, gate, 2)

        env.trips.saveTrip(tripId, "Поездка", null, start, start)

        val items = env.trips.observeItems(tripId).first()
        assertEquals(listOf(0, 0), items.map { it.item.dayIndex })
        assertEquals(listOf("Музей янтаря", "Королевские ворота"), items.map { it.place?.name })
    }

    @Test
    fun deletedTripDisappearsButIsStillSentToServer() = runTest {
        val env = Env(server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.sync.syncNow()

        env.trips.deleteTrip(tripId)
        assertTrue(env.trips.observeTrips().first().isEmpty())
        assertNull(env.trips.observeTrip(tripId).first())

        env.sync.syncNow()
        assertNotNull(env.requests.last().trips.single().deletedAt)
        // После подтверждения сервером строка удаляется с устройства окончательно.
        assertNull(env.store.trip(tripId))
    }

    @Test
    fun planBecomesEditableTrip() = runTest {
        val env = Env(server = echoServer())
        val planned = listOf(PlannedTripItem(museum, 0, "10:00", 90), PlannedTripItem(gate, 0, "12:00", 20))

        val tripId = env.trips.createTrip("Калининград", null, start, LocalDate(2027, 5, 2), emptyList(), planned)

        val items = env.trips.observeItems(tripId).first()
        assertEquals(listOf("Музей янтаря", "Королевские ворота"), items.map { it.place?.name })
        assertEquals(listOf(LocalTime(10, 0), LocalTime(12, 0)), items.map { it.item.startTime })
        assertEquals(LocalDate(2027, 5, 2), env.trips.observeTrip(tripId).first()?.endDate)
    }

    @Test
    fun logoutRequiresNoSyncWhenSignedOut() = runTest {
        val env = Env(server = echoServer())
        env.session.clear()
        // Без входа синхронизация не выполняется и на сервер не ходит.
        assertFalse(env.sync.syncNow())
        assertTrue(env.requests.isEmpty())
    }

    @Test
    fun notesAreOrderedByTimeNotByItsText() = runTest {
        val env = Env(server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        val times = listOf("2027-05-01T10:00:42.238Z", "2027-05-01T10:00:42.238003Z", "2027-05-01T10:00:43Z")
        for (time in times) {
            env.store.upsert(TripNote(time, tripId, createdAt = time, updatedAt = time), dirty = false)
        }

        assertEquals(times.reversed(), env.trips.observeNotes(tripId).first().map { it.createdAt })
    }

    // --- Фотографии заметок ---

    private val jpeg = byteArrayOf(1, 2, 3)

    @Test
    fun photosAreUploadedBeforeNoteIsSent() = runTest {
        val env = Env(server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        val first = env.photos.save(jpeg)
        val second = env.photos.save(jpeg)
        env.trips.saveNote(null, tripId, "Закат на косе", listOf(first, second))

        assertTrue(env.sync.syncNow())

        // На сервер ушли оба снимка, а в заметке — только серверные ссылки, в том же порядке.
        assertEquals(2, env.uploads)
        val expected = listOf("/media/user-1/photo-1.jpg", "/media/user-1/photo-2.jpg")
        assertEquals(expected, env.requests.single().notes.single().photos)
        assertEquals(expected, env.trips.observeNotes(tripId).first().single().photos)
        // Файлы с устройства убраны: дальше снимки показываются с сервера.
        assertTrue(env.photos.files.isEmpty())
    }

    @Test
    fun noteWithPhotoWaitsForNetwork() = runTest {
        var online = false
        val env = Env(upload = { if (online) HttpStatusCode.Created else throw IOException("offline") }, server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        val photo = env.photos.save(jpeg)
        env.trips.saveNote(null, tripId, "Без сети", listOf(photo))

        assertFalse(env.sync.syncNow())

        // Ничего не отправлено и не потеряно: заметка и файл ждут связи.
        assertTrue(env.requests.isEmpty())
        assertEquals(listOf(photo), env.trips.observeNotes(tripId).first().single().photos)
        assertEquals(1, env.photos.files.size)

        online = true
        assertTrue(env.sync.syncNow())
        assertEquals(listOf("/media/user-1/photo-1.jpg"), env.requests.last().notes.single().photos)
    }

    @Test
    fun photoRejectedByServerIsDroppedAndNoteStillSyncs() = runTest {
        val env = Env(upload = { HttpStatusCode.UnsupportedMediaType }, server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.saveNote(null, tripId, "Текст остаётся", listOf(env.photos.save(jpeg)))

        assertTrue(env.sync.syncNow())

        val sent = env.requests.single().notes.single()
        assertEquals("Текст остаётся", sent.text)
        assertTrue(sent.photos.isEmpty())
        assertTrue(env.photos.files.isEmpty())
    }

    @Test
    fun localReferencesNeverReachServer() = runTest {
        val env = Env(server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        val kept = env.photos.save(jpeg)
        val removed = env.photos.save(jpeg)
        env.trips.saveNote(null, tripId, "Первая", listOf(kept, removed))
        env.trips.saveNote(null, tripId, "Вторая", listOf(env.photos.save(jpeg)))
        // Не по порядку в списке: созданные в одно мгновение заметки могут встать как угодно.
        val notes = env.trips.observeNotes(tripId).first()
        val first = notes.single { it.text == "Первая" }
        val second = notes.single { it.text == "Вторая" }

        // Из первой заметки убрали снимок, вторую удалили целиком — до всякой синхронизации.
        env.trips.saveNote(first.id, tripId, "Первая", listOf(kept))
        env.trips.deleteNote(second.id)
        assertEquals(setOf(kept), env.photos.files.keys)

        env.sync.syncNow()

        assertEquals(1, env.uploads)
        val sent = env.requests.flatMap { it.notes }
        assertTrue(sent.flatMap { it.photos }.none { it.startsWith(LOCAL_PHOTO_PREFIX) })
        assertTrue(sent.single { it.id == second.id }.let { it.deletedAt != null && it.photos.isEmpty() })
    }

    @Test
    fun deletingTripRemovesItsLocalPhotos() = runTest {
        val env = Env(server = echoServer())
        val tripId = env.trips.saveTrip(null, "Поездка", null, start, start)
        env.trips.saveNote(null, tripId, "С фото", listOf(env.photos.save(jpeg)))

        env.trips.deleteTrip(tripId)
        env.sync.syncNow()

        assertTrue(env.photos.files.isEmpty())
        assertEquals(0, env.uploads)
    }
}
