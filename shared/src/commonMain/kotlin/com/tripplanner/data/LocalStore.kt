package com.tripplanner.data

import app.cash.sqldelight.db.SqlDriver
import com.tripplanner.db.AppDatabase
import com.tripplanner.db.SchemaQueries
import com.tripplanner.db.Trip_item
import com.tripplanner.db.Trip_note
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.Trip
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import com.tripplanner.db.Trip as TripRow

/** Драйвер SQLite создаётся по-разному на каждой платформе. */
expect fun createSqlDriver(): SqlDriver

const val DATABASE_NAME = "planner.db"

fun newId(): String = Uuid.random().toString()

/** Текущий момент в ISO 8601 — в таком виде время правки уходит на сервер. */
fun nowIso(): String = Clock.System.now().toString()

private val photosSerializer = ListSerializer(String.serializer())

/** Обёртка над локальной базой: переводит строки таблиц в модели приложения и обратно. */
class LocalStore(driver: SqlDriver) {
    val database = AppDatabase(driver)
    val queries: SchemaQueries = database.schemaQueries

    // --- Места ---

    fun savePlaces(places: Collection<Place>) {
        if (places.isEmpty()) return
        queries.transaction {
            for (place in places) {
                // Расстояние зависит от запроса, а не от места — в кэш оно не попадает.
                val clean = place.copy(distanceM = null)
                queries.upsertPlace(place.id, AppJson.encodeToString(Place.serializer(), clean))
            }
        }
    }

    fun place(id: String): Place? = queries.selectPlace(id).executeAsOneOrNull()?.let(::decodePlace)

    // --- Мелкие значения ---

    fun value(key: String): String? = queries.getValue(key).executeAsOneOrNull()

    fun putValue(key: String, value: String) {
        queries.putValue(key, value)
    }

    // --- Запись строк ---

    fun upsert(trip: Trip, dirty: Boolean) {
        queries.upsertTrip(
            trip.id, trip.title, trip.description, trip.startDate, trip.endDate, trip.coverUrl,
            trip.updatedAt, trip.deletedAt, dirty.toLong(),
        )
    }

    fun upsert(item: TripItem, dirty: Boolean) {
        queries.upsertItem(
            item.id, item.tripId, item.placeId, item.customTitle, item.customLat, item.customLon,
            item.dayIndex.toLong(), item.position.toLong(), item.startTime, item.durationMin?.toLong(),
            item.updatedAt, item.deletedAt, dirty.toLong(),
        )
    }

    fun upsert(note: TripNote, dirty: Boolean) {
        queries.upsertNote(
            note.id, note.tripId, note.itemId, note.text,
            AppJson.encodeToString(photosSerializer, note.photos),
            note.createdAt, note.updatedAt, note.deletedAt, dirty.toLong(),
        )
    }

    /** Стирает личные данные при выходе из аккаунта. Каталог и маршруты общие — остаются. */
    fun wipeUserData() {
        queries.transaction {
            queries.wipeTrips()
            queries.wipeItems()
            queries.wipeNotes()
            queries.wipeSyncCursor()
        }
    }
}

fun decodePlace(json: String): Place? =
    // Старая запись кэша могла не пережить обновление формата — тогда места как будто нет.
    runCatching { AppJson.decodeFromString(Place.serializer(), json) }.getOrNull()

fun TripRow.toModel() = Trip(
    id = id,
    title = title,
    description = description,
    startDate = start_date,
    endDate = end_date,
    coverUrl = cover_url,
    updatedAt = updated_at,
    deletedAt = deleted_at,
)

fun Trip_item.toModel() = TripItem(
    id = id,
    tripId = trip_id,
    placeId = place_id,
    customTitle = custom_title,
    customLat = custom_lat,
    customLon = custom_lon,
    dayIndex = day_index.toInt(),
    position = position.toInt(),
    startTime = start_time,
    durationMin = duration_min?.toInt(),
    updatedAt = updated_at,
    deletedAt = deleted_at,
)

fun Trip_note.toModel() = TripNote(
    id = id,
    tripId = trip_id,
    itemId = item_id,
    text = text,
    photos = runCatching { AppJson.decodeFromString(photosSerializer, photos) }.getOrDefault(emptyList()),
    createdAt = created_at,
    updatedAt = updated_at,
    deletedAt = deleted_at,
)

private fun Boolean.toLong(): Long = if (this) 1 else 0
