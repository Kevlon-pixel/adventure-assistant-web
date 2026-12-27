package com.tripplanner.data

import com.tripplanner.model.Place
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import com.tripplanner.model.TripSummary
import kotlin.math.ceil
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

private const val SECONDS_IN_DAY = 24 * 60 * 60

/** Шаг времени в плане дня: сервер, составляя план, так же округляет приход вверх. */
private const val TIME_STEP_S = 5 * 60

/** Тот же список, где пункт [at] и следующий за ним поменялись местами. */
internal fun <T> List<T>.swapped(at: Int): List<T> = toMutableList().apply { add(at, removeAt(at + 1)) }

/**
 * Время начала по порядку для дня, в котором пункт [at] поменяли местами со следующим.
 *
 * Первый в паре получает меньшее из двух времён, второй начинается после него и дороги. Обычно меньшее —
 * время прежнего первого; иначе день остался от перестановок, где время уходило вместе с местом.
 * Пункты дальше сохраняют своё время, если к ним успевают, иначе начинаются позже. Неизвестная дорога
 * не выдумывается: между парой остаётся прежний промежуток, а дальше пункты лишь не накладываются.
 *
 * Если кому-то пришлось бы начинаться уже после полуночи, время остаётся за позициями как было: сдвинуть
 * только часть пунктов значило бы наложить их друг на друга.
 */
internal fun startsAfterSwap(day: List<TripItem>, at: Int, roads: Map<Pair<String, String>, Double>): List<LocalTime?> {
    val kept = day.map { it.startTime }.toMutableList()
    val upper = kept[at]
    val lower = kept[at + 1]
    if (upper == null && lower == null) return kept
    // Время шло не по порядку: раньше в паре начинался её второй пункт.
    val reversed = upper != null && lower != null && lower < upper
    if (reversed) kept.add(at, kept.removeAt(at + 1))
    val first = kept[at]?.toSecondOfDay()
    val second = kept[at + 1]?.toSecondOfDay()

    val order = day.swapped(at)
    fun visit(index: Int) = (order[index].durationMin ?: 0) * 60
    fun roadTo(index: Int) = roads[order[index - 1].id to order[index].id]

    val starts = kept.map { it?.toSecondOfDay() }.toMutableList()
    // Когда освободимся после первого в паре; null — времени у него нет.
    val left = first?.plus(visit(at))
    val road = roadTo(at + 1)
    if (left != null && second != null) {
        starts[at + 1] = when {
            order[at].durationMin != null && road != null -> roundUp(left + road)
            order[at].durationMin != null && order[at + 1].durationMin != null ->
                left + (second - first - visit(if (reversed) at else at + 1)).coerceAtLeast(0)
            // Сколько длится посещение, неизвестно: и промежуток тоже.
            else -> maxOf(second, left)
        }
    }
    var now = (starts[at + 1]?.toDouble() ?: ((left ?: 0) + (road ?: 0.0))) + visit(at + 1)
    for (index in at + 2..order.lastIndex) {
        now += roadTo(index) ?: 0.0
        starts[index]?.let { start ->
            val moved = if (start >= now) start else roundUp(now)
            starts[index] = moved
            now = moved.toDouble()
        }
        now += visit(index)
    }
    if (starts.any { it != null && it >= SECONDS_IN_DAY }) return kept
    return starts.map { it?.let(LocalTime::fromSecondOfDay) }
}

/**
 * Время начала пункта [item], который встаёт последним в день [day]; null — времени у него нет.
 *
 * Своё время остаётся, если к нему успевают после прежнего последнего. Иначе пункт начинается, когда тот
 * закончится и пройдёт дорога; неизвестная дорога не выдумывается. Началось бы уже после полуночи — пункт
 * остаётся без времени: прежнее снова поставило бы его раньше тех, за кем он идёт.
 *
 * @param roads дорога в секундах от пункта к следующему; чего нет — неизвестно
 */
internal fun startAtDayEnd(
    day: List<TripItem>,
    item: TripItem,
    roads: Map<Pair<String, String>, Double> = emptyMap(),
): LocalTime? {
    val own = item.startTime ?: return null
    // Когда освободимся; null — времени в этом дне ещё ни у кого нет. Неизвестная длительность считается нулём.
    var free: Double? = null
    for ((index, row) in day.withIndex()) {
        val visit = (row.durationMin ?: 0) * 60
        val start = row.startTime?.toSecondOfDay()
        val road = if (index == 0) null else roads[day[index - 1].id to row.id]
        // В днях, где время уже шло не по порядку, важен самый поздний конец.
        free = if (start != null) maxOf(free ?: 0.0, (start + visit).toDouble()) else free?.plus((road ?: 0.0) + visit)
    }
    if (free == null) return own
    val road = roads[day.last().id to item.id]
    val arrive = free + (road ?: 0.0)
    if (own.toSecondOfDay() >= arrive) return own
    val start = if (road != null) roundUp(arrive) else ceil(arrive / 60).toInt() * 60
    return if (start < SECONDS_IN_DAY) LocalTime.fromSecondOfDay(start) else null
}

private fun roundUp(seconds: Double): Int = ceil(seconds / TIME_STEP_S).toInt() * TIME_STEP_S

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
                archived = existing?.archived,
            )
            store.upsert(trip, dirty = true)
            // Поездку сократили — пункты из исчезнувших дней переезжают в конец последнего дня,
            // иначе они остались бы в базе, но пропали с экрана.
            val lastDay = startDate.daysUntil(endDate)
            // Дорогу здесь не ждут: сохранение не должно зависеть от сети.
            for (item in store.itemsAfterDay(trip.id, lastDay)) moveToDayEnd(item, lastDay, now)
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

    /** Убирает поездку в архив до её окончания или возвращает оттуда. Если она уже там, ничего не записывается. */
    suspend fun setArchived(id: String, archived: Boolean) = write {
        store.transaction {
            val trip = store.trip(id)?.takeIf { it.deletedAt == null && (it.archived == true) != archived }
            if (trip != null) store.upsert(trip.copy(archived = archived, updatedAt = nowIso()), dirty = true)
        }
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

    /**
     * Меняет местами соседние пункты дня. Время начала остаётся за позицией и пересчитывается с учётом
     * дороги ([startsAfterSwap]); порядок и время записываются одной правкой.
     *
     * Если [secondId] уже не идёт сразу за [firstId], ничего не меняется: нажатие относилось к прежнему порядку.
     *
     * @param roads дорога в секундах от пункта к следующему в новом порядке; чего нет — неизвестно
     */
    suspend fun swapItems(firstId: String, secondId: String, roads: Map<Pair<String, String>, Double> = emptyMap()) =
        write {
            store.transaction {
                val first = store.item(firstId) ?: return@transaction
                val day = store.itemsOfDay(first.tripId, first.dayIndex)
                val at = day.indexOfFirst { it.id == firstId }
                if (at < 0 || day.getOrNull(at + 1)?.id != secondId) return@transaction
                val starts = startsAfterSwap(day, at, roads)
                val now = nowIso()
                // Позиции перенумеровываются подряд; записываются только реально изменившиеся строки.
                day.swapped(at).forEachIndexed { index, row ->
                    val changed = row.copy(position = index, startTime = starts[index])
                    if (changed != row) store.upsert(changed.copy(updatedAt = now), dirty = true)
                }
            }
        }

    /**
     * Переносит пункт в конец другого дня. День и время начала ([startAtDayEnd]) записываются одной правкой.
     *
     * @param roads дорога в секундах от пункта к следующему в новом дне; чего нет — неизвестно
     */
    suspend fun moveItemToDay(id: String, dayIndex: Int, roads: Map<Pair<String, String>, Double> = emptyMap()) =
        write {
            store.transaction {
                val item = store.item(id)?.takeIf { it.deletedAt == null } ?: return@transaction
                val trip = store.trip(item.tripId) ?: return@transaction
                // Пока строилась дорога, поездку могли сократить: в исчезнувшем дне пункт пропал бы с экрана.
                val day = dayIndex.coerceAtMost(trip.startDate.daysUntil(trip.endDate))
                if (item.dayIndex != day) moveToDayEnd(item, day, nowIso(), roads)
            }
        }

    suspend fun setItemSchedule(id: String, startTime: LocalTime?, durationMin: Int?) = write {
        val item = store.item(id) ?: return@write
        store.upsert(item.copy(startTime = startTime, durationMin = durationMin, updatedAt = nowIso()), dirty = true)
    }

    /**
     * Меняет время посещения пункта.
     *
     * @param shiftFollowing сдвинуть на ту же разницу начало следующих пунктов дня, у которых оно задано
     * @return false — время посещения сохранено, но следующие пункты не тронуты: хотя бы один из них
     *   начинался бы уже в другой день, а сдвинуть только часть значило бы наложить пункты друг на друга
     */
    suspend fun setItemDuration(id: String, durationMin: Int, shiftFollowing: Boolean): Boolean = write {
        store.transaction {
            val item = store.item(id)?.takeIf { it.deletedAt == null } ?: return@transaction true
            // Прежнее время не задано — неизвестно, на сколько сдвигать.
            val shiftS = if (shiftFollowing) (durationMin - (item.durationMin ?: durationMin)) * 60 else 0
            val following = if (shiftS == 0) {
                emptyList()
            } else {
                store.itemsOfDay(item.tripId, item.dayIndex).dropWhile { it.id != id }.drop(1).filter { it.startTime != null }
            }
            val starts = following.mapNotNull { it.startTime?.toSecondOfDay()?.plus(shiftS) }
            val fits = starts.all { it in 0 until SECONDS_IN_DAY }
            val now = nowIso()
            store.upsert(item.copy(durationMin = durationMin, updatedAt = now), dirty = true)
            if (fits) {
                following.zip(starts) { row, start ->
                    store.upsert(row.copy(startTime = LocalTime.fromSecondOfDay(start), updatedAt = now), dirty = true)
                }
            }
            fits
        }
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

    /** Вызывается внутри транзакции: день не изменится между чтением и записью. */
    private fun moveToDayEnd(
        item: TripItem,
        dayIndex: Int,
        now: String,
        roads: Map<Pair<String, String>, Double> = emptyMap(),
    ) {
        val start = startAtDayEnd(store.itemsOfDay(item.tripId, dayIndex), item, roads)
        val position = nextPosition(item.tripId, dayIndex)
        store.upsert(item.copy(dayIndex = dayIndex, position = position, startTime = start, updatedAt = now), dirty = true)
    }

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
