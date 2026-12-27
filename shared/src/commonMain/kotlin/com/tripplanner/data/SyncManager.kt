package com.tripplanner.data

import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.Trip
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Обмен прошёл, но часть строк сервер не принял: они остались на устройстве до исправления.
 *
 * @property trips названия поездок, в которых эти строки
 */
class EditsRejectedException(val trips: List<String>) : Exception("some edits were rejected")

data class SyncState(
    val running: Boolean = false,
    /** Сбой последней попытки или [EditsRejectedException]; null — всё отправлено или попыток не было. */
    val error: Throwable? = null,
    /** Время последней успешной синхронизации в ISO 8601. */
    val lastSuccessAt: String? = null,
)

/**
 * Синхронизация поездок с сервером.
 *
 * Приложение всегда пишет в локальную базу и помечает строку как изменённую (dirty).
 * Синхронизация отправляет такие строки и забирает всё, что изменилось на сервере после
 * сохранённого курсора. Конфликты разрешает сервер по времени правки: он возвращает
 * актуальную версию, а устройство её принимает.
 */
class SyncManager(
    private val store: LocalStore,
    private val api: Api,
    private val session: SessionStore,
    private val photos: PhotoStore,
    private val scope: CoroutineScope,
    clock: Clock = Clock.System,
) {
    private val _state = MutableStateFlow(SyncState(lastSuccessAt = store.value(KEY_LAST_SUCCESS)))
    val state: StateFlow<SyncState> = _state.asStateFlow()

    private val mutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val uploads = PhotoUploads(store, clock)

    // Всё ниже меняется только под mutex.

    /**
     * Строки, не принятые сервером, и время правки, с которым их отклонили: до исправления
     * или следующей синхронизации повторять их незачем.
     */
    private val refused = mutableMapOf<Pair<RowKind, String>, String>()

    /** Поездки, которые точно есть на сервере: он вернул их самих или их содержимое. */
    private val knownTrips = mutableSetOf<String>()
    private var retry: Job? = null
    private var failures = 0

    init {
        // Гостю синхронизировать нечего: сбой прежней синхронизации после выхода не показывается.
        scope.launch { session.user.collect { user -> if (user == null) _state.value = SyncState() } }
        scope.launch {
            for (request in requests) {
                // Серия быстрых правок (например, перестановка пунктов) уходит одним запросом.
                delay(DEBOUNCE_MS)
                // Всё, о чём просили за время паузы, уйдёт этим же запросом.
                requests.tryReceive()
                syncNow()
            }
        }
    }

    /** Просит синхронизироваться в фоне. Вызывается после каждой локальной правки. */
    fun requestSync() {
        requests.trySend(Unit)
    }

    /**
     * Просит синхронизироваться, если есть что отправить или сверить: приложение вернулось на экран или
     * появилась сеть. Отклонённые сервером строки поводом не считаются. Файлы, которые
     * не удалось стереть, сеть не нужна — они стираются и у гостя.
     */
    fun syncPending() {
        scope.launch {
            eraseDiscardedPhotos()
            if (session.user.value != null && mutex.withLock { hasWork() }) requestSync()
        }
    }

    /**
     * Выполняет [block], пока синхронизация стоит: стирать данные во время обмена нельзя.
     * Вызывать из него [syncNow] нельзя — он ждал бы сам себя.
     */
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }

    /** Действующая ссылка на снимок: серверная, если локальную в заметке ею уже заменили. */
    fun currentPhoto(ref: String): String = uploads.current(ref)

    /**
     * Запоминает, что файлы этих снимков больше не нужны. Вызывается в одной транзакции с правкой,
     * которая убрала их из заметок; стирает файлы [eraseDiscardedPhotos].
     */
    fun discardPhotos(refs: Collection<String>) = uploads.discard(refs.filter(::isLocalPhoto))

    /**
     * Синхронизируется немедленно. Возвращает true, если обмен с сервером удался; отдельные
     * строки он при этом мог не принять — о них говорит [state].
     */
    suspend fun syncNow(): Boolean {
        if (session.user.value == null) {
            // Гость: сервер о его поездках не знает, подтверждать удаление некому — удалённое
            // стирается сразу. Правки остаются помеченными и уйдут в аккаунт после входа.
            eraseDiscardedPhotos()
            if (session.dataOwnerId == null) mutex.withLock { forgetDeleted() }
            return false
        }
        return mutex.withLock {
            // Пока ждали очереди, пользователь мог выйти.
            if (session.user.value == null) return@withLock false
            _state.value = _state.value.copy(running = true)
            retry?.cancel()
            refused.clear()
            knownTrips.clear()
            try {
                eraseDiscardedPhotos()
                var unconfirmed = if (store.needsReview) reviewAfterUpgrade() else null
                // Если правок больше, чем помещается в один запрос, повторяем, пока не уйдут все.
                var rounds = 0
                do {
                    uploadPendingPhotos()
                    val request = collectChanges()
                    val response = api.sync(request)
                    apply(request, response)
                    unconfirmed?.let(::returnToQueue)
                    unconfirmed = null
                    eraseDiscardedPhotos()
                    rounds++
                } while (!unsent().isEmpty() && rounds < MAX_ROUNDS)
                val now = nowIso()
                store.putValue(KEY_LAST_SUCCESS, now)
                val rejected = refused
                    .filter { (row, stamp) -> store.pendingStamp(row.first, row.second) == stamp }.keys
                _state.value = SyncState(
                    lastSuccessAt = now,
                    error = if (rejected.isEmpty()) null else EditsRejectedException(tripTitles(rejected)),
                )
                if (unsent().isEmpty()) failures = 0 else retryAfterFailure()
                true
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(running = false)
                // Отменили только эту попытку (закрыли экран) — правки должны уйти и без неё.
                if (session.user.value != null && hasWork()) scheduleRetry()
                throw e
            } catch (e: Exception) {
                // Вход закончился: гостю сбой синхронизации не показывается, об этом скажет отдельное окно.
                _state.value = if (session.user.value == null) SyncState() else _state.value.copy(running = false, error = e)
                if (e.isTemporary() && hasWork()) retryAfterFailure()
                false
            }
        }
    }

    /** Названия поездок, к которым относятся эти строки. */
    private fun tripTitles(rows: Collection<Pair<RowKind, String>>): List<String> = rows
        .mapNotNull { (kind, id) ->
            when (kind) {
                RowKind.Trip -> id
                RowKind.Item -> store.item(id)?.tripId
                RowKind.Note -> store.note(id)?.tripId
            }
        }
        .distinct()
        .mapNotNull { store.trip(it)?.title }

    /** С каждым сбоем подряд пауза до следующей попытки вдвое больше. */
    private fun retryAfterFailure() {
        scheduleRetry()
        failures++
    }

    private fun scheduleRetry() {
        val pause = (RETRY_FIRST * (1 shl failures.coerceAtMost(RETRY_DOUBLINGS))).coerceAtMost(RETRY_MAX)
        retry = scope.launch {
            delay(pause)
            requestSync()
        }
    }

    private fun forgetDeleted() = store.transaction {
        store.dirtyNotes(Int.MAX_VALUE).filter { it.deletedAt != null }.forEach { store.eraseNote(it.id) }
        store.dirtyItems(Int.MAX_VALUE).filter { it.deletedAt != null }.forEach { store.eraseItem(it.id) }
        store.dirtyTrips(Int.MAX_VALUE).filter { it.deletedAt != null }.forEach { store.eraseTrip(it.id) }
    }

    /**
     * После обновления с прежней версии один раз сверяется с тем, что лежит на сервере. Прежняя
     * версия двигала курсор, не понимая городов, способа передвижения или архива, и снимала пометку с отклонённых правок.
     *
     * Из ответа берётся только неизвестное устройству: города, способ и архив. Остальное не применяется: строка, которая
     * считается отправленной, может хранить отклонённую правку, и сервер о ней не знает.
     *
     * @return такие строки: на сервере их нет либо там лежит другая версия
     */
    private suspend fun reviewAfterUpgrade(): Unconfirmed {
        val server = api.sync(SyncRequest(cursor = 0, trips = emptyList(), items = emptyList(), notes = emptyList()))
        val known = server.trips.associate { (RowKind.Trip to it.id) to it.updatedAt } +
            server.items.associate { (RowKind.Item to it.id) to it.updatedAt } +
            server.notes.associate { (RowKind.Note to it.id) to it.updatedAt }
        return store.transaction {
            for (trip in server.trips) {
                trip.destinations?.let { store.setUnknownDestinations(trip.id, it) }
                trip.travelProfile?.let { store.setUnknownTravelProfile(trip.id, it) }
                trip.archived?.let { store.setUnknownArchived(trip.id, it) }
            }
            val rows = store.cleanRows()
            Unconfirmed(
                toSend = rows.filter { (row, stamp) -> known[row]?.let { isLater(stamp, it) } ?: true },
                outdated = rows.filter { (row, stamp) -> known[row]?.let { isLater(it, stamp) } ?: false }
                    .mapKeys { (row, _) -> row.second },
            )
        }
    }

    /**
     * Строки, о правках которых сервер может не знать, и время этих правок.
     *
     * @property outdated на сервере версия новее. Обычно её принесёт следующий же обмен; если
     *   не принёс, устройство её уже видело, а строка хранит отклонённую правку. Отправлять её
     *   незачем: победит версия сервера и сотрёт текст с экрана
     */
    private class Unconfirmed(val toSend: Map<Pair<RowKind, String>, String>, val outdated: Map<String, String>)

    /**
     * Возвращает в очередь строки, найденные [reviewAfterUpgrade]. Вызывается после обычного обмена:
     * на запрос с начала сервер не сообщает об удалённом, и стереть его должен сначала этот обмен.
     * Время правки прежнее, поэтому удаление или правку новее такая строка не отменит.
     */
    private fun returnToQueue(unconfirmed: Unconfirmed) = store.transaction {
        for ((row, stamp) in unconfirmed.toSend) store.markDirty(row.first, row.second, stamp)
        store.rememberOutdated(unconfirmed.outdated)
        store.reviewDone()
    }

    private fun isLater(stamp: String, other: String): Boolean {
        val time = Instant.parseOrNull(stamp) ?: return false
        return Instant.parseOrNull(other)?.let { time > it } ?: false
    }

    /** Есть ли повод для обмена: неотправленные правки или незаконченная сверка после обновления. */
    private fun hasWork(): Boolean = store.needsReview || !unsent().isEmpty()

    /** Правки, которые сейчас есть смысл отправлять. */
    private class Unsent(val trips: List<Trip>, val items: List<TripItem>, val notes: List<TripNote>) {
        fun isEmpty(): Boolean = trips.isEmpty() && items.isEmpty() && notes.isEmpty()
    }

    private fun unsent(): Unsent {
        val (refusedTrips, trips) = store.dirtyTrips(Int.MAX_VALUE)
            .partition { refused[RowKind.Trip to it.id] == it.updatedAt }
        // Без своей поездки пункты и заметки сервер не примет — они ждут её исправления.
        // Если же поездка на сервере есть, отклонена только её правка, и содержимое уходит.
        val held = refusedTrips.map { it.id }.toSet() - knownTrips
        return Unsent(
            trips,
            store.dirtyItems(Int.MAX_VALUE)
                .filter { it.tripId !in held && refused[RowKind.Item to it.id] != it.updatedAt },
            store.dirtyNotes(Int.MAX_VALUE)
                .filter { it.tripId !in held && refused[RowKind.Note to it.id] != it.updatedAt },
        )
    }

    /** Часть правок, которая помещается в один запрос. */
    private fun nextBatch(): Unsent {
        val all = unsent()
        // Поездка в запрос не поместилась — её пункты и заметки ждут вместе с ней: пришедшие
        // раньше поездки сервер отклонил бы как чужие.
        val waiting = all.trips.drop(BATCH_SIZE).map { it.id }.toSet()
        return Unsent(
            all.trips.take(BATCH_SIZE),
            all.items.filter { it.tripId !in waiting }.take(BATCH_SIZE),
            all.notes.filter { it.tripId !in waiting }.take(BATCH_SIZE),
        )
    }

    private fun collectChanges(): SyncRequest {
        val batch = nextBatch()
        return SyncRequest(
            cursor = store.value(KEY_CURSOR)?.toLongOrNull() ?: 0,
            trips = batch.trips,
            items = batch.items,
            // Ссылка на файл устройства на сервер не уходит: другим устройствам она ничего
            // не скажет. Заметка с незагруженным фото дождётся его в следующем круге.
            notes = batch.notes
                .map { note -> note.copy(photos = note.photos.map { uploads.url(it) ?: it }) }
                .filter { note -> note.photos.none(::isLocalPhoto) },
        )
    }

    /**
     * Загружает на сервер фотографии изменённых заметок. Заметки при этом не меняются: ссылки
     * в них заменятся, когда сервер примет саму заметку, а до того файл остаётся на устройстве.
     *
     * Каждое фото обрабатывается отдельно: если связь оборвётся посередине, уже загруженные
     * снимки остаются загруженными. Сбой сети прерывает синхронизацию целиком — заметка уйдёт
     * в следующий раз вместе с оставшимися фото.
     */
    private suspend fun uploadPendingPhotos() {
        val pending = nextBatch().notes
            .filter { it.deletedAt == null }
            .flatMap { note -> note.photos.filter(::isLocalPhoto).map { ref -> note.id to ref } }
        for ((noteId, ref) in pending) {
            if (uploads.url(ref) != null) continue
            val bytes = photos.read(ref)
            // null — снимок не получится загрузить никогда: файл пропал либо сервер его
            // не принимает (слишком большой, не изображение). Такая ссылка из заметки убирается.
            val uploaded: String? = if (bytes == null) {
                null
            } else {
                try {
                    api.uploadImage(bytes)
                } catch (e: ApiException) {
                    if (e.status == STATUS_TOO_LARGE || e.status == STATUS_UNSUPPORTED) null else throw e
                }
            }
            if (uploaded != null) uploads.remember(ref, uploaded) else dropPhoto(noteId, ref)
        }
    }

    private fun dropPhoto(noteId: String, ref: String) {
        store.transaction {
            uploads.discard(listOf(ref))
            // Заметку читаем заново: пока шла загрузка, пользователь мог её изменить.
            val current = store.note(noteId) ?: return@transaction
            // Время правки прежнее: пользователь заметку не менял, и более новую версию
            // с другого устройства она затирать не должна.
            if (ref in current.photos) store.upsert(current.copy(photos = current.photos - ref), dirty = true)
        }
    }

    /**
     * Стирает файлы снимков, которые больше не нужны. Не получилось — файл остаётся в списке
     * до следующего раза: ни на правки, ни на обмен ими это не влияет.
     */
    suspend fun eraseDiscardedPhotos() {
        for (ref in uploads.discarded()) {
            try {
                photos.delete(ref)
                uploads.erased(ref)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            }
        }
    }

    private fun apply(request: SyncRequest, response: SyncResponse) {
        // Время правки каждой отправленной строки. Если к моменту ответа оно в базе другое,
        // пользователь успел изменить строку снова — её нельзя ни затирать, ни считать отправленной.
        val sent = mapOf(
            RowKind.Trip to request.trips.associate { it.id to it.updatedAt },
            RowKind.Item to request.items.associate { it.id to it.updatedAt },
            RowKind.Note to request.notes.associate { it.id to it.updatedAt },
        )

        /**
         * Пользователь эту строку больше не увидит: удалена она сама либо её поездка. Пока сервер
         * не решил судьбу удалённой поездки, она может вернуться — и строка вместе с ней.
         */
        fun hidden(kind: RowKind, id: String): Boolean {
            val tripId = when (kind) {
                RowKind.Trip -> id
                RowKind.Item -> store.item(id)?.takeIf { it.deletedAt == null }?.tripId
                RowKind.Note -> store.note(id)?.takeIf { it.deletedAt == null }?.tripId
            }
            if (tripId == null) return true
            val trip = store.trip(tripId) ?: return true
            return trip.deletedAt != null && (kind == RowKind.Trip || store.pendingStamp(RowKind.Trip, tripId) == null)
        }

        /** Строку изменили на устройстве после отправки: серверную версию применять нельзя. */
        fun editedSince(kind: RowKind, id: String): Boolean {
            val pending = store.pendingStamp(kind, id)
            return pending != null && pending != sent.getValue(kind)[id]
        }

        // Эти строки остаются неотправленными. Серверная версия такой строки, если она пришла
        // в этом же ответе, не применяется: она затёрла бы правку, которую ещё исправят.
        // Причина отказа неважна: снять пометку значило бы молча потерять правку при выходе.
        val kept = response.rejected.map { it.entity to it.id }.toSet()

        fun skip(kind: RowKind, id: String): Boolean = editedSince(kind, id) || (kind.code to id) in kept

        knownTrips += response.trips.map { it.id } + response.items.map { it.tripId } + response.notes.map { it.tripId }
        store.savePlaces(response.places)
        // Локальные ссылки строк, которые заменяет или стирает ответ сервера.
        val released = mutableListOf<String>()
        store.transaction {
            for (trip in response.trips) {
                if (skip(RowKind.Trip, trip.id)) continue
                if (trip.deletedAt != null) {
                    released += store.notes(trip.id).flatMap { it.photos }.filter(::isLocalPhoto)
                    store.eraseTrip(trip.id)
                } else {
                    // Старый сервер о городах, способе передвижения и архиве не знает и в ответе их не передаёт.
                    val known = store.trip(trip.id)
                    val received = trip.copy(
                        destinations = trip.destinations ?: known?.destinations,
                        travelProfile = if (response.knowsTravelProfile) trip.travelProfile else known?.travelProfile,
                        archived = trip.archived ?: known?.archived,
                    )
                    store.upsert(received, dirty = false)
                }
            }
            for (item in response.items) {
                if (skip(RowKind.Item, item.id)) continue
                if (item.deletedAt != null) store.eraseItem(item.id) else store.upsert(item, dirty = false)
            }
            for (note in response.notes) {
                if (skip(RowKind.Note, note.id)) continue
                released += store.note(note.id)?.photos.orEmpty().filter(::isLocalPhoto)
                if (note.deletedAt != null) store.eraseNote(note.id) else store.upsert(note, dirty = false)
            }
            for (rejection in response.rejected) {
                val kind = RowKind.entries.firstOrNull { it.code == rejection.entity } ?: continue
                val stamp = sent.getValue(kind)[rejection.id] ?: continue
                // Правку, сделанную после отправки, этот отказ не касается.
                if (store.pendingStamp(kind, rejection.id) != stamp) continue
                if (hidden(kind, rejection.id)) {
                    // Подтвердить удаление сервер не сможет, а исправить невидимую строку некому.
                    if (kind == RowKind.Note) {
                        released += store.note(rejection.id)?.photos.orEmpty().filter(::isLocalPhoto)
                    }
                    store.erase(kind, rejection.id)
                } else {
                    refused[kind to rejection.id] = stamp
                }
            }
            uploads.confirm(released)
            uploads.discard(released)
            store.putValue(KEY_CURSOR, response.cursor.toString())
        }
    }

    private companion object {
        const val KEY_CURSOR = "sync_cursor"
        const val KEY_LAST_SUCCESS = "sync_last_success"
        const val DEBOUNCE_MS = 800L
        const val BATCH_SIZE = 400
        const val MAX_ROUNDS = 10
        val RETRY_FIRST = 5.seconds
        val RETRY_MAX = 5.minutes
        const val RETRY_DOUBLINGS = 6
        const val STATUS_TOO_LARGE = 413
        const val STATUS_UNSUPPORTED = 415
    }
}
