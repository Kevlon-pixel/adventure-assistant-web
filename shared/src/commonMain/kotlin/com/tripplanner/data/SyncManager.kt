package com.tripplanner.data

import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SyncState(
    val running: Boolean = false,
    /** Текст ошибки последней попытки; null — последняя попытка удалась или попыток не было. */
    val error: String? = null,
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
    scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(SyncState(lastSuccessAt = store.value(KEY_LAST_SUCCESS)))
    val state: StateFlow<SyncState> = _state.asStateFlow()

    private val mutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (request in requests) {
                // Серия быстрых правок (например, перестановка пунктов) уходит одним запросом.
                delay(DEBOUNCE_MS)
                syncNow()
            }
        }
    }

    /** Просит синхронизироваться в фоне. Вызывается после каждой локальной правки. */
    fun requestSync() {
        requests.trySend(Unit)
    }

    /** Синхронизируется немедленно. Возвращает true при успехе. */
    suspend fun syncNow(): Boolean {
        if (session.user.value == null) return false
        return mutex.withLock {
            _state.value = _state.value.copy(running = true)
            try {
                // Если правок больше, чем помещается в один запрос, повторяем, пока не уйдут все.
                var rounds = 0
                do {
                    uploadPendingPhotos()
                    val request = collectChanges()
                    val response = api.sync(request)
                    apply(request, response)
                    rounds++
                } while (hasMoreChanges() && rounds < MAX_ROUNDS)
                val now = nowIso()
                store.putValue(KEY_LAST_SUCCESS, now)
                _state.value = SyncState(lastSuccessAt = now)
                true
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(running = false)
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(running = false, error = e.userMessage())
                false
            }
        }
    }

    private fun collectChanges(): SyncRequest {
        val q = store.queries
        return SyncRequest(
            cursor = store.value(KEY_CURSOR)?.toLongOrNull() ?: 0,
            trips = q.dirtyTrips(BATCH_SIZE).executeAsList().map { it.toModel() },
            items = q.dirtyItems(BATCH_SIZE).executeAsList().map { it.toModel() },
            // Заметка со ссылкой на файл устройства на сервер не уходит: другим устройствам
            // такая ссылка ничего не скажет. Она дождётся загрузки фото в следующем круге.
            notes = q.dirtyNotes(BATCH_SIZE).executeAsList().map { it.toModel() }
                .filter { note -> note.photos.none(::isLocalPhoto) },
        )
    }

    /**
     * Загружает на сервер фотографии изменённых заметок и подменяет локальные ссылки серверными.
     *
     * Каждое фото обрабатывается отдельно: если связь оборвётся посередине, уже загруженные
     * снимки остаются загруженными. Сбой сети прерывает синхронизацию целиком — заметка уйдёт
     * в следующий раз вместе с оставшимися фото.
     */
    private suspend fun uploadPendingPhotos() {
        val pending = store.queries.dirtyNotes(BATCH_SIZE).executeAsList()
            .map { it.toModel() }
            .filter { it.deletedAt == null }
            .flatMap { note -> note.photos.filter(::isLocalPhoto).map { ref -> note.id to ref } }

        for ((noteId, ref) in pending) {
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
            store.queries.transaction {
                // Заметку читаем заново: пока шла загрузка, пользователь мог её изменить.
                val current = store.queries.selectNote(noteId).executeAsOneOrNull()?.toModel() ?: return@transaction
                if (ref !in current.photos) return@transaction
                val replaced = current.photos.mapNotNull { if (it == ref) uploaded else it }
                store.upsert(current.copy(photos = replaced, updatedAt = nowIso()), dirty = true)
            }
            photos.delete(ref)
        }
    }

    private fun hasMoreChanges(): Boolean {
        val q = store.queries
        return q.dirtyTrips(1).executeAsList().isNotEmpty() ||
            q.dirtyItems(1).executeAsList().isNotEmpty() ||
            q.dirtyNotes(1).executeAsList().isNotEmpty()
    }

    private fun apply(request: SyncRequest, response: SyncResponse) {
        val q = store.queries
        // Время правки каждой отправленной строки. Если к моменту ответа оно в базе другое,
        // пользователь успел изменить строку снова — её нельзя ни затирать, ни считать отправленной.
        val sentTrips = request.trips.associate { it.id to it.updatedAt }
        val sentItems = request.items.associate { it.id to it.updatedAt }
        val sentNotes = request.notes.associate { it.id to it.updatedAt }

        store.savePlaces(response.places)
        q.transaction {
            for (trip in response.trips) {
                val local = q.selectTrip(trip.id).executeAsOneOrNull()
                if (local != null && local.dirty == 1L && local.updated_at != sentTrips[trip.id]) continue
                if (trip.deletedAt != null) {
                    q.deleteTrip(trip.id)
                    q.deleteItemsOfTrip(trip.id)
                    q.deleteNotesOfTrip(trip.id)
                } else {
                    store.upsert(trip, dirty = false)
                }
            }
            for (item in response.items) {
                val local = q.selectItem(item.id).executeAsOneOrNull()
                if (local != null && local.dirty == 1L && local.updated_at != sentItems[item.id]) continue
                if (item.deletedAt != null) q.deleteItem(item.id) else store.upsert(item, dirty = false)
            }
            for (note in response.notes) {
                val local = q.selectNote(note.id).executeAsOneOrNull()
                if (local != null && local.dirty == 1L && local.updated_at != sentNotes[note.id]) continue
                if (note.deletedAt != null) q.deleteNote(note.id) else store.upsert(note, dirty = false)
            }
            // Отклонённые сервером строки повторно не отправляются: исход не изменится,
            // а очередь синхронизации иначе застряла бы на них навсегда.
            for (rejection in response.rejected) {
                when (rejection.entity) {
                    "trip" -> sentTrips[rejection.id]?.let { q.clearTripDirty(rejection.id, it) }
                    "item" -> sentItems[rejection.id]?.let { q.clearItemDirty(rejection.id, it) }
                    "note" -> sentNotes[rejection.id]?.let { q.clearNoteDirty(rejection.id, it) }
                }
            }
            q.putValue(KEY_CURSOR, response.cursor.toString())
        }
    }

    private companion object {
        const val KEY_CURSOR = "sync_cursor"
        const val KEY_LAST_SUCCESS = "sync_last_success"
        const val DEBOUNCE_MS = 800L
        const val BATCH_SIZE = 400L
        const val MAX_ROUNDS = 10
        const val STATUS_TOO_LARGE = 413
        const val STATUS_UNSUPPORTED = 415
    }
}
