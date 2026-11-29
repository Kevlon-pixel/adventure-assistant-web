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
    /** Сбой последней попытки; null — последняя попытка удалась или попыток не было. */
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
    scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(SyncState(lastSuccessAt = store.value(KEY_LAST_SUCCESS)))
    val state: StateFlow<SyncState> = _state.asStateFlow()

    private val mutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)

    init {
        // Гостю синхронизировать нечего: сбой прежней синхронизации после выхода не показывается.
        scope.launch { session.user.collect { user -> if (user == null) _state.value = SyncState() } }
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
        if (session.user.value == null) {
            // Гость: сервер о его поездках не знает, подтверждать удаление некому — удалённое
            // стирается сразу. Правки остаются помеченными и уйдут в аккаунт после входа.
            if (session.dataOwnerId == null) mutex.withLock { forgetDeleted() }
            return false
        }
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
                } while (store.hasDirty() && rounds < MAX_ROUNDS)
                val now = nowIso()
                store.putValue(KEY_LAST_SUCCESS, now)
                _state.value = SyncState(lastSuccessAt = now)
                true
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(running = false)
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(running = false, error = e)
                false
            }
        }
    }

    private fun forgetDeleted() = store.transaction {
        store.dirtyNotes(Int.MAX_VALUE).filter { it.deletedAt != null }.forEach { store.eraseNote(it.id) }
        store.dirtyItems(Int.MAX_VALUE).filter { it.deletedAt != null }.forEach { store.eraseItem(it.id) }
        store.dirtyTrips(Int.MAX_VALUE).filter { it.deletedAt != null }.forEach { store.eraseTrip(it.id) }
    }

    private fun collectChanges(): SyncRequest = SyncRequest(
        cursor = store.value(KEY_CURSOR)?.toLongOrNull() ?: 0,
        trips = store.dirtyTrips(BATCH_SIZE),
        items = store.dirtyItems(BATCH_SIZE),
        // Заметка со ссылкой на файл устройства на сервер не уходит: другим устройствам
        // такая ссылка ничего не скажет. Она дождётся загрузки фото в следующем круге.
        notes = store.dirtyNotes(BATCH_SIZE).filter { note -> note.photos.none(::isLocalPhoto) },
    )

    /**
     * Загружает на сервер фотографии изменённых заметок и подменяет локальные ссылки серверными.
     *
     * Каждое фото обрабатывается отдельно: если связь оборвётся посередине, уже загруженные
     * снимки остаются загруженными. Сбой сети прерывает синхронизацию целиком — заметка уйдёт
     * в следующий раз вместе с оставшимися фото.
     */
    private suspend fun uploadPendingPhotos() {
        val pending = store.dirtyNotes(BATCH_SIZE)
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
            store.transaction {
                // Заметку читаем заново: пока шла загрузка, пользователь мог её изменить.
                val current = store.note(noteId) ?: return@transaction
                if (ref !in current.photos) return@transaction
                val replaced = current.photos.mapNotNull { if (it == ref) uploaded else it }
                store.upsert(current.copy(photos = replaced, updatedAt = nowIso()), dirty = true)
            }
            photos.delete(ref)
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

        /** Строку изменили на устройстве после отправки: серверную версию применять нельзя. */
        fun editedSince(kind: RowKind, id: String): Boolean {
            val pending = store.pendingStamp(kind, id)
            return pending != null && pending != sent.getValue(kind)[id]
        }

        store.savePlaces(response.places)
        store.transaction {
            for (trip in response.trips) {
                if (editedSince(RowKind.Trip, trip.id)) continue
                if (trip.deletedAt != null) store.eraseTrip(trip.id) else store.upsert(trip, dirty = false)
            }
            for (item in response.items) {
                if (editedSince(RowKind.Item, item.id)) continue
                if (item.deletedAt != null) store.eraseItem(item.id) else store.upsert(item, dirty = false)
            }
            for (note in response.notes) {
                if (editedSince(RowKind.Note, note.id)) continue
                if (note.deletedAt != null) store.eraseNote(note.id) else store.upsert(note, dirty = false)
            }
            // Отклонённые сервером строки повторно не отправляются: исход не изменится,
            // а очередь синхронизации иначе застряла бы на них навсегда.
            for (rejection in response.rejected) {
                val kind = RowKind.entries.firstOrNull { it.code == rejection.entity } ?: continue
                sent.getValue(kind)[rejection.id]?.let { store.clearDirty(kind, rejection.id, it) }
            }
            store.putValue(KEY_CURSOR, response.cursor.toString())
        }
    }

    private companion object {
        const val KEY_CURSOR = "sync_cursor"
        const val KEY_LAST_SUCCESS = "sync_last_success"
        const val DEBOUNCE_MS = 800L
        const val BATCH_SIZE = 400
        const val MAX_ROUNDS = 10
        const val STATUS_TOO_LARGE = 413
        const val STATUS_UNSUPPORTED = 415
    }
}
