package com.tripplanner.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.cash.sqldelight.db.SqlDriver
import com.tripplanner.db.AppDatabase
import com.tripplanner.db.SchemaQueries
import com.tripplanner.db.Trip_item
import com.tripplanner.db.Trip_note
import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.Route
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import com.tripplanner.model.TripSummary
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import com.tripplanner.db.Trip as TripRow

/** Драйвер SQLite создаётся по-разному на каждой платформе. */
expect fun createSqlDriver(): SqlDriver

const val DATABASE_NAME = "planner.db"

fun newId(): String = Uuid.random().toString()

/** Текущий момент в ISO 8601 — в таком виде время правки уходит на сервер. */
fun nowIso(): String = Clock.System.now().toString()

private val photosSerializer = ListSerializer(String.serializer())
private val destinationsSerializer = ListSerializer(TripDestination.serializer())
private val outdatedSerializer = MapSerializer(String.serializer(), String.serializer())

/**
 * Локальная база приложения. Единственное место, где есть SQL и строки таблиц: наружу
 * отдаются только модели приложения. Сами операции синхронные — в какой поток их
 * выносить, решает вызывающий; потоки изменений считаются на [io].
 */
class LocalStore(driver: SqlDriver, private val io: CoroutineDispatcher = Dispatchers.Default) {
    private val queries: SchemaQueries = AppDatabase(driver).schemaQueries

    /** Несколько правок одним неделимым действием. */
    fun <T> transaction(block: () -> T): T = queries.transactionWithResult { block() }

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

    // --- Поездки ---

    fun observeTrips(): Flow<List<TripSummary>> = queries.selectTrips().asFlow().mapToList(io).map { rows ->
        rows.map { row ->
            TripSummary(
                trip = Trip(
                    id = row.id,
                    title = row.title,
                    description = row.description,
                    startDate = LocalDate.parse(row.start_date),
                    endDate = LocalDate.parse(row.end_date),
                    coverUrl = row.cover_url,
                    updatedAt = row.updated_at,
                    destinations = row.destinations?.let(::decodeDestinations),
                    travelProfile = row.travel_profile?.let(::travelProfile),
                    archived = row.archived?.toBoolean(),
                ),
                itemsCount = row.items_count.toInt(),
            )
        }
    }

    /** Поездка вместе с меткой удаления: скрывать ли удалённую, решает вызывающий. */
    fun observeTrip(id: String): Flow<Trip?> =
        queries.selectTrip(id).asFlow().mapToOneOrNull(io).map { it?.toModel() }

    fun trip(id: String): Trip? = queries.selectTrip(id).executeAsOneOrNull()?.toModel()

    fun upsert(trip: Trip, dirty: Boolean) {
        queries.upsertTrip(
            trip.id, trip.title, trip.description, trip.startDate.toString(), trip.endDate.toString(),
            trip.coverUrl, trip.updatedAt, trip.deletedAt, dirty.toLong(),
            trip.destinations?.let { AppJson.encodeToString(destinationsSerializer, it) },
            trip.travelProfile?.code,
            trip.archived?.toLong(),
        )
    }

    /** Записывает города поездки, если приложение их ещё не знает. Остальное, включая пометку, не меняется. */
    fun setUnknownDestinations(tripId: String, destinations: List<TripDestination>) {
        queries.setUnknownDestinations(AppJson.encodeToString(destinationsSerializer, destinations), tripId)
    }

    /** Записывает способ передвижения, если он в поездке не выбран. Остальное, включая пометку, не меняется. */
    fun setUnknownTravelProfile(tripId: String, profile: TravelProfile) {
        queries.setUnknownTravelProfile(profile.code, tripId)
    }

    /** Записывает, в архиве ли поездка, если приложение этого ещё не знает. Остальное, включая пометку, не меняется. */
    fun setUnknownArchived(tripId: String, archived: Boolean) {
        queries.setUnknownArchived(archived.toLong(), tripId)
    }

    /** Стирает поездку вместе с её пунктами и заметками. */
    fun eraseTrip(id: String) {
        queries.transaction {
            queries.deleteTrip(id)
            queries.deleteItemsOfTrip(id)
            queries.deleteNotesOfTrip(id)
        }
    }

    // --- Пункты расписания ---

    fun observeItems(tripId: String): Flow<List<PlannedItem>> =
        queries.selectItems(tripId).asFlow().mapToList(io).map { rows ->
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
                        startTime = row.start_time?.let(LocalTime::parse),
                        durationMin = row.duration_min?.toInt(),
                        updatedAt = row.updated_at,
                    ),
                    place = row.place_json?.let(::decodePlace),
                )
            }
        }

    fun item(id: String): TripItem? = queries.selectItem(id).executeAsOneOrNull()?.toModel()

    /** Пункты дня по порядку. */
    fun itemsOfDay(tripId: String, dayIndex: Int): List<TripItem> =
        queries.selectItemsOfDay(tripId, dayIndex.toLong()).executeAsList().map { it.toModel() }

    /** Пункты дней после [dayIndex] — те, что выпадут из поездки, если её сократить. */
    fun itemsAfterDay(tripId: String, dayIndex: Int): List<TripItem> =
        queries.selectItemsAfterDay(tripId, dayIndex.toLong()).executeAsList().map { it.toModel() }

    fun upsert(item: TripItem, dirty: Boolean) {
        queries.upsertItem(
            item.id, item.tripId, item.placeId, item.customTitle, item.customLat, item.customLon,
            item.dayIndex.toLong(), item.position.toLong(), item.startTime?.toString(),
            item.durationMin?.toLong(), item.updatedAt, item.deletedAt, dirty.toLong(),
        )
    }

    fun eraseItem(id: String) {
        queries.deleteItem(id)
    }

    // --- Заметки ---

    fun observeNotes(tripId: String): Flow<List<TripNote>> =
        queries.selectNotes(tripId).asFlow().mapToList(io).map { rows ->
            // Порядок по тексту времени неточен: в записи опускаются нули в конце долей секунды,
            // и «42.238Z» как строка стоит после более позднего «42.238003Z».
            rows.map { it.toModel() }.sortedByDescending { Instant.parseOrNull(it.createdAt) }
        }

    fun notes(tripId: String): List<TripNote> = queries.selectNotes(tripId).executeAsList().map { it.toModel() }

    fun note(id: String): TripNote? = queries.selectNote(id).executeAsOneOrNull()?.toModel()

    fun upsert(note: TripNote, dirty: Boolean) {
        queries.upsertNote(
            note.id, note.tripId, note.itemId, note.text,
            AppJson.encodeToString(photosSerializer, note.photos),
            note.createdAt, note.updatedAt, note.deletedAt, dirty.toLong(),
        )
    }

    fun eraseNote(id: String) {
        queries.deleteNote(id)
    }

    // --- Очередь синхронизации ---
    // Строка с пометкой dirty изменена на устройстве и ещё не подтверждена сервером.

    fun dirtyTrips(limit: Int): List<Trip> = queries.dirtyTrips(limit.toLong()).executeAsList().map { it.toModel() }

    fun dirtyItems(limit: Int): List<TripItem> =
        queries.dirtyItems(limit.toLong()).executeAsList().map { it.toModel() }

    fun dirtyNotes(limit: Int): List<TripNote> =
        queries.dirtyNotes(limit.toLong()).executeAsList().map { it.toModel() }

    fun hasDirty(): Boolean = dirtyTrips(1).isNotEmpty() || dirtyItems(1).isNotEmpty() || dirtyNotes(1).isNotEmpty()

    /** Строки, которые считаются отправленными, и время их правки. */
    fun cleanRows(): Map<Pair<RowKind, String>, String> = queries.cleanRows().executeAsList()
        .associate { row -> (RowKind.entries.first { it.code == row.kind } to row.id) to row.updated_at }

    /** Возвращает строку в очередь отправки, если с правки [stamp] она не менялась. */
    fun markDirty(kind: RowKind, id: String, stamp: String) {
        when (kind) {
            RowKind.Trip -> queries.markTripDirty(id, stamp)
            RowKind.Item -> queries.markItemDirty(id, stamp)
            RowKind.Note -> queries.markNoteDirty(id, stamp)
        }
    }

    /**
     * Приложение обновилось и ещё не сверилось с сервером: прежняя версия снимала пометку
     * и с отклонённых правок, поэтому [hasDirty] о них пока не знает.
     */
    val needsReview: Boolean get() = value(KEY_REVIEW) != null

    fun reviewDone() {
        queries.deleteValue(KEY_REVIEW)
    }

    /**
     * Запоминает строки с отклонёнными правками, которые отправлять нельзя: на сервере лежит более
     * новая версия. Ключ — id строки, значение — время её правки.
     */
    fun rememberOutdated(rows: Map<String, String>) {
        if (rows.isNotEmpty()) putValue(KEY_OUTDATED, AppJson.encodeToString(outdatedSerializer, rows))
    }

    /** Изменённая с тех пор строка — здесь или сервером — уже не в счёт: время правки у неё другое. */
    private fun hasOutdated(): Boolean {
        val rows = value(KEY_OUTDATED)?.let { AppJson.decodeFromString(outdatedSerializer, it) } ?: return false
        return cleanRows().any { (row, stamp) -> rows[row.second] == stamp }
    }

    /** Есть ли на устройстве правки, которых нет на сервере, — в том числе возможные, см. [needsReview]. */
    fun mayHaveUnsent(): Boolean = needsReview || hasDirty() || hasOutdated()

    fun erase(kind: RowKind, id: String) = when (kind) {
        RowKind.Trip -> eraseTrip(id)
        RowKind.Item -> eraseItem(id)
        RowKind.Note -> eraseNote(id)
    }

    /** Время правки неотправленной строки либо null, если строки нет или она уже отправлена. */
    fun pendingStamp(kind: RowKind, id: String): String? = when (kind) {
        RowKind.Trip -> queries.selectTrip(id).executeAsOneOrNull()?.takeIf { it.dirty == 1L }?.updated_at
        RowKind.Item -> queries.selectItem(id).executeAsOneOrNull()?.takeIf { it.dirty == 1L }?.updated_at
        RowKind.Note -> queries.selectNote(id).executeAsOneOrNull()?.takeIf { it.dirty == 1L }?.updated_at
    }

    // --- Маршруты ---

    fun route(key: String): SavedRoute? = queries.selectRoute(key).executeAsOneOrNull()?.let { row ->
        runCatching { AppJson.decodeFromString(Route.serializer(), row.json) }.getOrNull()
            ?.let { SavedRoute(it, Instant.fromEpochSeconds(row.saved_at)) }
    }

    fun saveRoute(key: String, route: Route, savedAt: Instant) {
        queries.upsertRoute(key, AppJson.encodeToString(Route.serializer(), route), savedAt.epochSeconds)
    }

    // --- Мелкие значения ---

    fun value(key: String): String? = queries.getValue(key).executeAsOneOrNull()

    fun putValue(key: String, value: String) {
        queries.putValue(key, value)
    }

    /**
     * Стирает личные данные при выходе из аккаунта. Каталог и маршруты общие — остаются.
     *
     * Проверка и стирание неделимы: правка, сделанная в последний момент, не пропадёт.
     *
     * @param discardUnsent стирать, даже если есть неотправленные правки
     * @return false — неотправленные правки есть, ничего не стёрто
     */
    fun wipeUserData(discardUnsent: Boolean): Boolean = transaction {
        if (!discardUnsent && mayHaveUnsent()) return@transaction false
        queries.wipeTrips()
        queries.wipeItems()
        queries.wipeNotes()
        queries.wipeSyncState()
        true
    }

    private companion object {
        /** Ставят миграции базы 1.sqm и 2.sqm, стирает [reviewDone] или выход из аккаунта. */
        const val KEY_REVIEW = "refetch_trips"
        const val KEY_OUTDATED = "unsent_before_upgrade"
    }
}

/** Сохранённый на устройстве маршрут и когда он получен от сервера. */
data class SavedRoute(val route: Route, val savedAt: Instant)

/** Вид синхронизируемой строки. [code] — как её называет сервер в списке отклонённых. */
enum class RowKind(val code: String) {
    Trip("trip"),
    Item("item"),
    Note("note"),
}

private fun decodePlace(json: String): Place? =
    // Старая запись кэша могла не пережить обновление формата — тогда места как будто нет.
    runCatching { AppJson.decodeFromString(Place.serializer(), json) }.getOrNull()

/** Как способ передвижения записан в базе. */
private val TravelProfile.code: String
    get() = when (this) {
        TravelProfile.Foot -> "foot"
        TravelProfile.Car -> "car"
    }

private fun travelProfile(code: String): TravelProfile? = TravelProfile.entries.firstOrNull { it.code == code }

private fun decodeDestinations(json: String): List<TripDestination>? =
    // Непрочитанные города — неизвестные: на сервер они не уйдут и сохранённое там не затрут.
    runCatching { AppJson.decodeFromString(destinationsSerializer, json) }.getOrNull()

private fun TripRow.toModel() = Trip(
    id = id,
    title = title,
    description = description,
    startDate = LocalDate.parse(start_date),
    endDate = LocalDate.parse(end_date),
    coverUrl = cover_url,
    updatedAt = updated_at,
    deletedAt = deleted_at,
    destinations = destinations?.let(::decodeDestinations),
    travelProfile = travel_profile?.let(::travelProfile),
    archived = archived?.toBoolean(),
)

private fun Trip_item.toModel() = TripItem(
    id = id,
    tripId = trip_id,
    placeId = place_id,
    customTitle = custom_title,
    customLat = custom_lat,
    customLon = custom_lon,
    dayIndex = day_index.toInt(),
    position = position.toInt(),
    startTime = start_time?.let(LocalTime::parse),
    durationMin = duration_min?.toInt(),
    updatedAt = updated_at,
    deletedAt = deleted_at,
)

private fun Trip_note.toModel() = TripNote(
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

private fun Long.toBoolean(): Boolean = this != 0L
