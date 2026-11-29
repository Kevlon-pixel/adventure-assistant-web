package com.tripplanner.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.tripplanner.model.Place
import com.tripplanner.model.Plan
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.Trip
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import com.tripplanner.model.TripSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/**
 * Поездки пользователя. Все операции работают с локальной базой — поэтому приложение
 * одинаково ведёт себя с сетью и без неё; отправкой на сервер занимается [SyncManager].
 */
class TripRepository(
    private val store: LocalStore,
    private val sync: SyncManager,
    private val photos: PhotoStore,
) {
    private val q = store.queries
    private val io = Dispatchers.Default

    // --- Чтение ---

    fun observeTrips(): Flow<List<TripSummary>> = q.selectTrips().asFlow().mapToList(io).map { rows ->
        rows.map { row ->
            TripSummary(
                trip = Trip(
                    id = row.id,
                    title = row.title,
                    description = row.description,
                    startDate = row.start_date,
                    endDate = row.end_date,
                    coverUrl = row.cover_url,
                    updatedAt = row.updated_at,
                ),
                itemsCount = row.items_count.toInt(),
            )
        }
    }

    fun observeTrip(id: String): Flow<Trip?> =
        q.selectTrip(id).asFlow().mapToOneOrNull(io).map { row -> row?.toModel()?.takeIf { it.deletedAt == null } }

    fun observeItems(tripId: String): Flow<List<PlannedItem>> =
        q.selectItems(tripId).asFlow().mapToList(io).map { rows ->
            rows.map { row ->
                PlannedItem(
                    item = TripItem(
                        id = row.id,
                        tripId = row.trip_id,
                        placeId = row.place_id,
                        customTitle = row.custom_title,
                        customLat = row.custom_lat,
                        customLon = row.custom_lon,
                        dayIndex = row.day_index.toInt(),
                        position = row.position.toInt(),
                        startTime = row.start_time,
                        durationMin = row.duration_min?.toInt(),
                        updatedAt = row.updated_at,
                    ),
                    place = row.place_json?.let(::decodePlace),
                )
            }
        }

    fun observeNotes(tripId: String): Flow<List<TripNote>> =
        q.selectNotes(tripId).asFlow().mapToList(io).map { rows -> rows.map { it.toModel() } }

    // --- Поездка ---

    /** Создаёт поездку (id == null) или обновляет существующую. Возвращает её id. */
    suspend fun saveTrip(
        id: String?,
        title: String,
        description: String?,
        startDate: LocalDate,
        endDate: LocalDate,
    ): String = write {
        val existing = id?.let { q.selectTrip(it).executeAsOneOrNull()?.toModel() }
        val now = nowIso()
        val trip = Trip(
            id = existing?.id ?: newId(),
            title = title.trim(),
            description = description?.trim()?.takeIf { it.isNotEmpty() },
            startDate = startDate.toString(),
            endDate = endDate.toString(),
            coverUrl = existing?.coverUrl,
            updatedAt = now,
        )
        q.transaction {
            store.upsert(trip, dirty = true)
            // Поездку сократили — пункты из исчезнувших дней переезжают в конец последнего дня,
            // иначе они остались бы в базе, но пропали с экрана.
            val lastDay = startDate.daysUntil(endDate)
            val overflow = q.selectItemsAfterDay(trip.id, lastDay.toLong()).executeAsList()
            var position = nextPosition(trip.id, lastDay)
            for (row in overflow) {
                store.upsert(
                    row.toModel().copy(dayIndex = lastDay, position = position++, updatedAt = now),
                    dirty = true,
                )
            }
        }
        trip.id
    }

    suspend fun deleteTrip(id: String) {
        val localPhotos = write {
            val trip = q.selectTrip(id).executeAsOneOrNull()?.toModel() ?: return@write emptyList()
            val now = nowIso()
            // Достаточно пометить удалённой саму поездку: её пункты и заметки сервер и другие
            // устройства перестают показывать вместе с ней.
            val orphaned = mutableListOf<String>()
            q.transaction {
                store.upsert(trip.copy(deletedAt = now, updatedAt = now), dirty = true)
                // Ещё не загруженные фото заметок этой поездки больше не нужны: ссылки на них
                // убираются, чтобы синхронизация не пыталась отправить удалённые файлы.
                for (row in q.selectNotes(id).executeAsList()) {
                    val note = row.toModel()
                    val local = note.photos.filter(::isLocalPhoto)
                    if (local.isNotEmpty()) {
                        orphaned += local
                        store.upsert(note.copy(photos = note.photos - local.toSet()), dirty = row.dirty == 1L)
                    }
                }
            }
            orphaned
        }
        deleteLocalPhotos(localPhotos)
    }

    // --- Пункты расписания ---

    suspend fun addPlace(tripId: String, place: Place, dayIndex: Int) = write {
        q.transaction {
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
        val item = q.selectItem(id).executeAsOneOrNull()?.toModel() ?: return@write
        val now = nowIso()
        store.upsert(item.copy(deletedAt = now, updatedAt = now), dirty = true)
    }

    /** Сдвигает пункт внутри дня: delta = -1 — выше, +1 — ниже. */
    suspend fun moveItem(id: String, delta: Int) = write {
        val item = q.selectItem(id).executeAsOneOrNull()?.toModel() ?: return@write
        val day = q.selectItemsOfDay(item.tripId, item.dayIndex.toLong()).executeAsList().map { it.toModel() }
        val from = day.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in day.indices) return@write
        val reordered = day.toMutableList().apply { add(to, removeAt(from)) }
        val now = nowIso()
        q.transaction {
            // Позиции перенумеровываются подряд; записываются только реально изменившиеся строки.
            reordered.forEachIndexed { index, row ->
                if (row.position != index) store.upsert(row.copy(position = index, updatedAt = now), dirty = true)
            }
        }
    }

    suspend fun moveItemToDay(id: String, dayIndex: Int) = write {
        val item = q.selectItem(id).executeAsOneOrNull()?.toModel() ?: return@write
        if (item.dayIndex == dayIndex) return@write
        store.upsert(
            item.copy(dayIndex = dayIndex, position = nextPosition(item.tripId, dayIndex), updatedAt = nowIso()),
            dirty = true,
        )
    }

    suspend fun setItemSchedule(id: String, startTime: String?, durationMin: Int?) = write {
        val item = q.selectItem(id).executeAsOneOrNull()?.toModel() ?: return@write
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
        val removed = write {
            val existing = id?.let { q.selectNote(it).executeAsOneOrNull()?.toModel() }
            val now = nowIso()
            val note = existing?.copy(text = text.trim(), photos = photos, updatedAt = now)
                ?: TripNote(
                    id = newId(),
                    tripId = tripId,
                    text = text.trim(),
                    photos = photos,
                    createdAt = now,
                    updatedAt = now,
                )
            store.upsert(note, dirty = true)
            existing?.photos.orEmpty() - photos.toSet()
        }
        deleteLocalPhotos(removed)
    }

    suspend fun deleteNote(id: String) {
        val removed = write {
            val note = q.selectNote(id).executeAsOneOrNull()?.toModel() ?: return@write emptyList()
            val now = nowIso()
            // На сервер уходит метка удаления; ссылок на файлы устройства в ней быть не должно.
            store.upsert(
                note.copy(photos = note.photos.filterNot(::isLocalPhoto), deletedAt = now, updatedAt = now),
                dirty = true,
            )
            note.photos
        }
        deleteLocalPhotos(removed)
    }

    // --- Рекомендации ---

    /** Превращает сгенерированный сервером план в обычную редактируемую поездку. */
    suspend fun createFromPlan(title: String, startDate: LocalDate, endDate: LocalDate, plan: Plan): String = write {
        val now = nowIso()
        val trip = Trip(
            id = newId(),
            title = title.trim(),
            startDate = startDate.toString(),
            endDate = endDate.toString(),
            updatedAt = now,
        )
        q.transaction {
            store.upsert(trip, dirty = true)
            store.savePlaces(plan.days.flatMap { day -> day.stops.map { it.place } })
            for (day in plan.days) {
                day.stops.forEachIndexed { index, stop ->
                    store.upsert(
                        TripItem(
                            id = newId(),
                            tripId = trip.id,
                            placeId = stop.place.id,
                            dayIndex = day.dayIndex,
                            position = index,
                            startTime = stop.startTime,
                            durationMin = stop.durationMin,
                            updatedAt = now,
                        ),
                        dirty = true,
                    )
                }
            }
        }
        trip.id
    }

    // --- Внутреннее ---

    private fun nextPosition(tripId: String, dayIndex: Int): Int =
        (q.selectItemsOfDay(tripId, dayIndex.toLong()).executeAsList().maxOfOrNull { it.position } ?: -1).toInt() + 1

    /** Стирает с устройства файлы фотографий, которые ещё не были загружены на сервер. */
    private suspend fun deleteLocalPhotos(refs: Collection<String>) {
        for (ref in refs) if (isLocalPhoto(ref)) photos.delete(ref)
    }

    /** Выполняет правку вне главного потока и ставит синхронизацию в очередь. */
    private suspend fun <T> write(block: () -> T): T {
        val result = withContext(io) { block() }
        sync.requestSync()
        return result
    }
}
