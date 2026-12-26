package com.tripplanner.data

import com.tripplanner.model.Place
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import com.tripplanner.model.TripSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil

/**
 * Место, которое сразу попадает в план новой поездки.
 *
 * @property startTime время начала в виде «10:30»; null — не задано
 */
data class PlannedTripItem(val place: Place, val dayIndex: Int, val startTime: String?, val durationMin: Int?)

/**
 * Поездки пользователя. Все операции работают с локальной базой — поэтому приложение
 * одинаково ведёт себя с сетью и без неё; отправкой на сервер занимается [SyncManager].
 */
class TripRepository(
    private val store: LocalStore,
    private val sync: SyncManager,
) {
    private val io = Dispatchers.Default

    // --- Чтение ---

    fun observeTrips(): Flow<List<TripSummary>> = store.observeTrips()

    /** Поездка либо null, если её нет или она удалена. */
    fun observeTrip(id: String): Flow<Trip?> = store.observeTrip(id).map { it?.takeIf { trip -> trip.deletedAt == null } }

    fun observeItems(tripId: String): Flow<List<PlannedItem>> = store.observeItems(tripId)

    fun observeNotes(tripId: String): Flow<List<TripNote>> = store.observeNotes(tripId)

    // --- Поездка ---

    /** Создаёт поездку (id == null) или обновляет существующую. Возвращает её id. */
    suspend fun saveTrip(
        id: String?,
        title: String,
        description: String?,
        startDate: LocalDate,
        endDate: LocalDate,
    ): String = write {
        store.transaction {
            // Внутри транзакции синхронизация не вклинится между чтением и записью: города,
            // которые форма не показывает, не вернутся к прежним.
            val existing = id?.let(store::trip)
            val now = nowIso()
            val trip = Trip(
                id = existing?.id ?: newId(),
                title = title.trim(),
                description = description.trimmedOrNull(),
                startDate = startDate,
                endDate = endDate,
                coverUrl = existing?.coverUrl,
                updatedAt = now,
                destinations = existing?.destinations,
                travelProfile = existing?.travelProfile,
            )
            store.upsert(trip, dirty = true)
            // Поездку сократили — пункты из исчезнувших дней переезжают в конец последнего дня,
            // иначе они остались бы в базе, но пропали с экрана.
            val lastDay = startDate.daysUntil(endDate)
            var position = nextPosition(trip.id, lastDay)
            for (item in store.itemsAfterDay(trip.id, lastDay)) {
                store.upsert(item.copy(dayIndex = lastDay, position = position++, updatedAt = now), dirty = true)
            }
            trip.id
        }
    }

    /**
     * Создаёт поездку вместе с городами и пунктами и возвращает её id. Пункты одного дня
     * встают в том порядке, в каком перечислены в [planned].
     *
     * @param travelProfile способ передвижения; null — не выбран
     */
    suspend fun createTrip(
        title: String,
        description: String?,
        startDate: LocalDate,
        endDate: LocalDate,
        destinations: List<TripDestination>,
        planned: List<PlannedTripItem>,
        travelProfile: TravelProfile? = null,
    ): String = write {
        val now = nowIso()
        val trip = Trip(
            id = newId(),
            title = title.trim(),
            description = description.trimmedOrNull(),
            startDate = startDate,
            endDate = endDate,
            updatedAt = now,
            destinations = destinations,
            travelProfile = travelProfile,
        )
        store.transaction {
            store.upsert(trip, dirty = true)
            store.savePlaces(planned.map { it.place })
            for ((dayIndex, day) in planned.groupBy { it.dayIndex }) {
                day.forEachIndexed { position, item ->
                    store.upsert(
                        TripItem(
                            id = newId(),
                            tripId = trip.id,
                            placeId = item.place.id,
                            dayIndex = dayIndex,
                            position = position,
                            startTime = item.startTime?.let(LocalTime::parse),
                            durationMin = item.durationMin,
                            updatedAt = now,
                        ),
                        dirty = true,
                    )
                }
            }
        }
        trip.id
    }

    /** Меняет способ передвижения. Если маршрут уже считается так, ничего не записывается и не отправляется. */
    suspend fun setTravelProfile(id: String, profile: TravelProfile) {
        val changed = withContext(io) {
            store.transaction {
                val trip = store.trip(id)?.takeIf { it.deletedAt == null && it.routeProfile != profile }
                if (trip != null) store.upsert(trip.copy(travelProfile = profile, updatedAt = nowIso()), dirty = true)
                trip != null
            }
        }
        if (changed) sync.requestSync()
    }

    suspend fun deleteTrip(id: String) {
        write {
            val trip = store.trip(id) ?: return@write
            val now = nowIso()
            // Достаточно пометить удалённой саму поездку: её пункты и заметки сервер и другие
            // устройства перестают показывать вместе с ней.
            store.transaction {
                store.upsert(trip.copy(deletedAt = now, updatedAt = now), dirty = true)
                // Ещё не загруженные фото заметок этой поездки больше не нужны: ссылки на них
                // убираются, чтобы синхронизация не пыталась отправить удалённые файлы.
                for (note in store.notes(id)) {
                    val local = note.photos.filter(::isLocalPhoto)
                    if (local.isNotEmpty()) {
                        sync.discardPhotos(local)
                        // Заметка с локальной ссылкой заведомо не отправлена: пометка остаётся.
                        store.upsert(note.copy(photos = note.photos - local.toSet()), dirty = true)
                    }
                }
            }
        }
        eraseDiscardedPhotos()
    }

    // --- Пункты расписания ---

    suspend fun addPlace(tripId: String, place: Place, dayIndex: Int) = write {
        store.transaction {
            store.savePlaces(listOf(place))
            store.upsert(
                TripItem(
                    id = newId(),
                    tripId = tripId,
                    placeId = place.id,
                    dayIndex = dayIndex,
                    position = nextPosition(tripId, dayIndex),
                    durationMin = place.visitDurationMin,
                    updatedAt = nowIso(),
                ),
                dirty = true,
            )
        }
    }

    suspend fun removeItem(id: String) = write {
        val item = store.item(id) ?: return@write
        val now = nowIso()
        store.upsert(item.copy(deletedAt = now, updatedAt = now), dirty = true)
    }

    /** Сдвигает пункт внутри дня: delta = -1 — выше, +1 — ниже. */
    suspend fun moveItem(id: String, delta: Int) = write {
        val item = store.item(id) ?: return@write
        val day = store.itemsOfDay(item.tripId, item.dayIndex)
        val from = day.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in day.indices) return@write
        val reordered = day.toMutableList().apply { add(to, removeAt(from)) }
        val now = nowIso()
        store.transaction {
            // Позиции перенумеровываются подряд; записываются только реально изменившиеся строки.
            reordered.forEachIndexed { index, row ->
                if (row.position != index) store.upsert(row.copy(position = index, updatedAt = now), dirty = true)
            }
        }
    }

    suspend fun moveItemToDay(id: String, dayIndex: Int) = write {
        val item = store.item(id) ?: return@write
        if (item.dayIndex == dayIndex) return@write
        store.upsert(
            item.copy(dayIndex = dayIndex, position = nextPosition(item.tripId, dayIndex), updatedAt = nowIso()),
            dirty = true,
        )
    }

    suspend fun setItemSchedule(id: String, startTime: LocalTime?, durationMin: Int?) = write {
        val item = store.item(id) ?: return@write
        store.upsert(item.copy(startTime = startTime, durationMin = durationMin, updatedAt = nowIso()), dirty = true)
    }

    // --- Заметки ---

    /**
     * Создаёт заметку (id == null) или обновляет существующую.
     *
     * @param photos все фотографии заметки по порядку: и уже загруженные на сервер,
     *   и только что выбранные (локальные ссылки из [PhotoStore])
     */
    suspend fun saveNote(id: String?, tripId: String, text: String, photos: List<String> = emptyList()) {
        write {
            store.transaction {
                // Пока заметку правили, синхронизация могла сменить локальные ссылки серверными.
                // Внутри транзакции замена не вклинится между чтением и записью.
                val current = photos.map(sync::currentPhoto)
                val existing = id?.let(store::note)
                val now = nowIso()
                val note = existing?.copy(text = text.trim(), photos = current, updatedAt = now)
                    ?: TripNote(
                        id = newId(),
                        tripId = tripId,
                        text = text.trim(),
                        photos = current,
                        createdAt = now,
                        updatedAt = now,
                    )
                store.upsert(note, dirty = true)
                sync.discardPhotos(existing?.photos.orEmpty() - current.toSet())
            }
        }
        eraseDiscardedPhotos()
    }

    /** Действующая ссылка на снимок: после отправки заметки локальная сменяется серверной. */
    fun currentPhoto(ref: String): String = sync.currentPhoto(ref)

    suspend fun deleteNote(id: String) {
        write {
            store.transaction {
                val note = store.note(id) ?: return@transaction
                val now = nowIso()
                // На сервер уходит метка удаления; ссылок на файлы устройства в ней быть не должно.
                store.upsert(
                    note.copy(photos = note.photos.filterNot(::isLocalPhoto), deletedAt = now, updatedAt = now),
                    dirty = true,
                )
                sync.discardPhotos(note.photos)
            }
        }
        eraseDiscardedPhotos()
    }

    /** Стирает с устройства снимки, которые так и не вошли ни в одну заметку. */
    suspend fun discardPhotos(refs: Collection<String>) {
        withContext(io) { sync.discardPhotos(refs) }
        eraseDiscardedPhotos()
    }

    // --- Внутреннее ---

    private fun String?.trimmedOrNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    private fun nextPosition(tripId: String, dayIndex: Int): Int =
        (store.itemsOfDay(tripId, dayIndex).maxOfOrNull { it.position } ?: -1) + 1

    /** Файлы стираются после правки: сбой её не отменяет, а оставшееся сотрётся в следующий раз. */
    private suspend fun eraseDiscardedPhotos() = withContext(io) { sync.eraseDiscardedPhotos() }

    /** Выполняет правку вне главного потока и ставит синхронизацию в очередь. */
    private suspend fun <T> write(block: () -> T): T {
        val result = withContext(io) { block() }
        sync.requestSync()
        return result
    }
}
