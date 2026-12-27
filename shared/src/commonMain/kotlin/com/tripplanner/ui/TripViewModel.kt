package com.tripplanner.ui

import androidx.lifecycle.viewModelScope
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.MAX_NOTE_PHOTOS
import com.tripplanner.data.MAX_NOTE_TEXT_LENGTH
import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMapTooLargeException
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.TripRepository
import com.tripplanner.data.boundsOf
import com.tripplanner.data.compressPhoto
import com.tripplanner.data.limitInput
import com.tripplanner.data.offlineNeeds
import com.tripplanner.data.planOfflineAreas
import com.tripplanner.data.swapped
import com.tripplanner.data.symbolCount
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.Route
import com.tripplanner.model.RouteLeg
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripNote
import com.tripplanner.model.TripStart
import com.tripplanner.res.Res
import com.tripplanner.res.duration_shift_failed
import com.tripplanner.res.notes_photos_partly_failed
import com.tripplanner.res.offline_storage_failed
import com.tripplanner.res.offline_too_large
import com.tripplanner.res.trip_unarchived
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.launchCatching
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.delete
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Состояние построения маршрута дня. */
sealed interface RouteState {
    /** В дне меньше двух точек с координатами, считая точку старта, — строить нечего. */
    data object None : RouteState

    data object Loading : RouteState

    data class Ready(val route: Route) : RouteState

    data class Failed(val reason: UiText) : RouteState
}

/** Сколько перестановка и перенос ждут дорогу в новом порядке; дольше экран казался бы зависшим. */
private val ROAD_WAIT = 3.seconds

/** Предел сервера: дальше маршрут уже не строится, а точки соединяются прямыми. */
private val TravelProfile.maxDistanceM: Double
    get() = when (this) {
        TravelProfile.Foot -> 50_000.0
        TravelProfile.Car -> 1_000_000.0
    }

/**
 * Маршрут, который можно показать; null — его нет либо это прямые через полмира: тысячи
 * километров пешком дорогой не являются.
 */
internal val RouteState.shown: Route?
    get() = (this as? RouteState.Ready)?.route?.takeUnless { it.approximate && it.distanceM > it.profile.maxDistanceM }

/**
 * Правка существующей заметки в окне.
 *
 * @property original фотографии заметки до правки: остальные добавлены в этом окне, и если
 *   от них откажутся, их файлы нужно стереть
 */
data class NoteEdit(val noteId: String, val text: String, val photos: List<String>, val original: List<String>) {
    val canSave: Boolean
        get() = (text.isNotBlank() || photos.isNotEmpty()) && text.symbolCount() <= MAX_NOTE_TEXT_LENGTH

    fun isNew(photo: String): Boolean = photo !in original
}

/**
 * @property trip null — поездка ещё читается из базы
 * @property missing поездки нет: её удалили здесь или на другом устройстве — экрану пора закрыться
 * @property today с ним сравнивается последний день поездки
 * @property archived поездку только что убрали в архив — экрану пора закрыться
 * @property items, notes null — список ещё читается из базы; пустой — данных действительно нет
 * @property routeAttempt номер попытки построить маршрут: растёт, когда пользователь просит повторить
 * @property draftText, draftPhotos новая, ещё не отправленная заметка
 * @property swapping место, которое меняется с предыдущим: перестановка ждёт дорогу; null — ничего не меняется
 * @property movingToDay места, которые переносятся в другой день и ждут дорогу
 * @property importingPhotos true, пока выбранные снимки сжимаются и сохраняются на устройстве
 */
data class TripState(
    val today: LocalDate = today(),
    val trip: Trip? = null,
    val missing: Boolean = false,
    val archived: Boolean = false,
    val items: List<PlannedItem>? = null,
    val notes: List<TripNote>? = null,
    val selectedDay: Int = 0,
    val route: RouteState = RouteState.None,
    val routeAttempt: Int = 0,
    val offlineMap: OfflineMapState = OfflineMapState.Unknown,
    val draftText: String = "",
    val draftPhotos: List<String> = emptyList(),
    val noteEdit: NoteEdit? = null,
    val importingPhotos: Boolean = false,
    val swapping: String? = null,
    val movingToDay: Set<String> = emptySet(),
    val message: UiText? = null,
) {
    val profile: TravelProfile get() = trip?.routeProfile ?: TravelProfile.Foot

    /** Убрать в архив можно действующую поездку: закончившаяся уже там. */
    val canArchive: Boolean get() = trip?.isArchived(today) == false

    /** Вернуть можно убранную вручную, пока её даты не прошли: дальше в архиве её держат они. */
    val canUnarchive: Boolean get() = trip?.archived == true && !trip.isOver(today)

    /** Дни поездки по порядку: индекс — номер дня, которым помечены пункты расписания. */
    val days: List<LocalDate> get() = trip?.let { tripDays(it.startDate, it.endDate) }.orEmpty()

    /** Выбранный день. После сокращения поездки прежнего дня может уже не существовать. */
    val day: Int get() = selectedDay.coerceIn(0, (days.size - 1).coerceAtLeast(0))

    val dayItems: List<PlannedItem>? get() = items?.filter { it.item.dayIndex == day }

    /** Есть ли что сдвигать вслед за временем посещения: после пункта стоят места со временем начала. */
    fun canShiftAfter(item: PlannedItem): Boolean = item.item.durationMin != null &&
        dayItems.orEmpty().dropWhile { it.item.id != item.item.id }.drop(1).any { it.item.startTime != null }

    /** Город каждого дня; пусто — города у поездки не указаны. */
    val dayCities: List<TripDestination> get() = citiesByDay(trip?.destinations.orEmpty(), days.size)

    /** Откуда начинается выбранный день; null — точка старта не задана. */
    val dayStart: TripStart? get() = dayCities.getOrNull(day)?.start

    /** Точки старта всех дней поездки, каждая один раз. */
    val starts: List<TripStart> get() = dayCities.mapNotNull { it.start }.distinct()

    /** Участок, в который попадают все точки всех дней поездки; null — точек с координатами нет. */
    val mapBounds: MapArea? get() = boundsOf(items.orEmpty().mapNotNull { it.point() } + starts.map { it.point })

    /** Что должно быть на карте, сохранённой для работы без сети; пусто — сохранять нечего. */
    val mapNeeds: List<MapArea>
        get() = offlineNeeds(items.orEmpty().mapNotNull { it.point() }, starts.map { it.point }, dayCities.distinct())

    /**
     * Точки маршрута дня по порядку. День с точкой старта начинается и заканчивается в ней.
     * Пока поездка не прочитана, точка старта неизвестна и строить маршрут рано.
     */
    fun routePoints(day: Int): List<GeoPoint> {
        if (trip == null) return emptyList()
        val places = items.orEmpty().filter { it.item.dayIndex == day }.mapNotNull { it.point() }
        val start = dayCities.getOrNull(day)?.start?.point
        return if (start == null || places.isEmpty()) places else listOf(start) + places + start
    }

    /** Ответ сервера именно для нынешних мест и способа, даже если показывать его нельзя; null — его ещё нет. */
    val dayRoute: Route?
        get() = (route as? RouteState.Ready)?.route
            ?.takeIf { it.profile == profile && it.legs.size == routePoints(day).size - 1 }

    /**
     * Дорога выбранного дня по отрезкам, вместе с возвратом к точке старта; пусто — ехать некуда,
     * null — маршрут этого дня ещё не построен или скрыт.
     */
    val dayLegs: List<RouteLeg>?
        get() {
            if (routePoints(day).size < 2) return emptyList()
            return dayRoute?.takeIf { route.shown != null }?.legs
        }

    /** Дорога от последнего места обратно к точке старта; null — старта нет или путь неизвестен. */
    val returnLeg: RouteLeg?
        get() = if (dayStart == null || dayItems?.lastOrNull()?.point() == null) null else dayLegs?.lastOrNull()

    /** Когда день закончится у точки старта; null — неизвестно или это уже другой день. */
    val returnTime: LocalTime?
        get() {
            val back = returnLeg ?: return null
            val last = dayItems?.lastOrNull()?.item ?: return null
            val end = dayOverview.total?.endMinutes ?: last.startTime?.let { start ->
                last.durationMin?.let { start.hour * 60 + start.minute + it + (back.durationS / 60).roundToInt() }
            }
            return end?.takeIf { it < 24 * 60 }?.let { LocalTime(it / 60, it % 60) }
        }

    val canSendDraft: Boolean get() = !importingPhotos && (draftText.isNotBlank() || draftPhotos.isNotEmpty())
    val canAddDraftPhoto: Boolean get() = !importingPhotos && draftPhotos.size < MAX_NOTE_PHOTOS
}

/**
 * Город каждого из [days] дней поездки. Даты могли изменить, не трогая городов: лишние дни
 * относятся к последнему городу, а не поместившиеся не показываются.
 */
internal fun citiesByDay(destinations: List<TripDestination>, days: Int): List<TripDestination> {
    val last = destinations.lastOrNull() ?: return emptyList()
    val planned = destinations.flatMap { city -> List(city.days) { city } }
    return List(days) { planned.getOrElse(it) { last } }
}

internal fun PlannedItem.point(): GeoPoint? {
    val lat = lat
    val lon = lon
    return if (lat != null && lon != null) GeoPoint(lat, lon) else null
}

/** Куда попадут выбранные снимки: в новую заметку или в ту, что правится в окне. */
enum class PhotoTarget { Draft, Edit }

class TripViewModel(
    private val tripId: String,
    private val trips: TripRepository,
    private val catalog: CatalogRepository,
    private val photos: PhotoStore,
    private val offlineMaps: OfflineMaps,
    // Загрузка карты не привязана к экрану: начатая, она продолжается и после ухода с него.
    private val appScope: CoroutineScope,
    today: LocalDate = today(),
) : StateViewModel<TripState>(TripState(today)) {
    /** Записи идут в фоне: без очереди из двух быстрых нажатий могло бы победить первое. */
    private val profileEdits = Mutex()

    /** Перестановки и переносы ждут дорогу: без очереди вторая правка считалась бы по дню до первой. */
    private val orderEdits = Mutex()

    init {
        viewModelScope.launch {
            trips.observeTrip(tripId).collect { trip -> update { it.copy(trip = trip, missing = trip == null) } }
        }
        viewModelScope.launch { trips.observeItems(tripId).collect { list -> update { it.copy(items = list) } } }
        viewModelScope.launch { trips.observeNotes(tripId).collect(::showNotes) }
        viewModelScope.launch { offlineMaps.observe(tripId).collect { map -> update { it.copy(offlineMap = map) } } }
        // Отказ мог случиться, пока экран был закрыт: о причине говорим при возвращении.
        viewModelScope.launch {
            offlineMaps.refused(tripId).filter { it }.collect {
                update { it.copy(message = uiText(Res.string.offline_too_large)) }
                offlineMaps.refusalShown(tripId)
            }
        }
        // Маршрут пересчитывается, когда меняется выбранный день, состав или порядок его точек,
        // точка старта либо способ передвижения, и когда просят повторить. Правки времени и заметок на маршрут
        // не влияют.
        viewModelScope.launch {
            state
                .map { Triple(it.profile, it.routePoints(it.day), it.routeAttempt) }
                .distinctUntilChanged()
                .collectLatest { (profile, points) -> buildRoute(profile, points) }
        }
    }

    /**
     * Синхронизация могла заменить локальные ссылки на снимки серверными и стереть файлы:
     * в открытом окне правки ссылки меняются следом.
     */
    private fun showNotes(notes: List<TripNote>) = update { state ->
        state.copy(
            notes = notes,
            noteEdit = state.noteEdit?.let { edit ->
                edit.copy(photos = edit.photos.map(trips::currentPhoto), original = edit.original.map(trips::currentPhoto))
            },
        )
    }

    private suspend fun buildRoute(profile: TravelProfile, points: List<GeoPoint>) {
        if (points.size < 2) {
            update { it.copy(route = RouteState.None) }
            return
        }
        update { it.copy(route = RouteState.Loading) }
        val result = try {
            RouteState.Ready(catalog.route(profile, points))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RouteState.Failed(e.toUiText())
        }
        update { it.copy(route = result) }
    }

    /** Строит маршрут заново после сбоя — например, когда связь вернулась. */
    fun retryRoute() = update { if (it.route is RouteState.Failed) it.copy(routeAttempt = it.routeAttempt + 1) else it }

    fun selectDay(day: Int) = update { it.copy(selectedDay = day) }

    /** Выбор хранится в поездке: с ним она откроется в следующий раз и на других устройствах. */
    fun setProfile(profile: TravelProfile) =
        edit { profileEdits.withLock { trips.setTravelProfile(tripId, profile) } }

    /** Экран закрывается сам: удалённая поездка пропадает из базы, и состояние получает missing. */
    fun delete() = edit { trips.deleteTrip(tripId) }

    /** Экран закрывается сам: состояние получает archived. */
    fun archive() = edit {
        trips.setArchived(tripId, true)
        update { it.copy(archived = true) }
    }

    fun unarchive() = edit {
        trips.setArchived(tripId, false)
        update { it.copy(message = uiText(Res.string.trip_unarchived)) }
    }

    /** Экран снова виден: пока его не было, поездка могла закончиться. */
    fun setToday(today: LocalDate) = update { it.copy(today = today) }

    /**
     * Меняет местами соседние места дня; время второго считается по дороге в новом порядке.
     *
     * Пока она строится, экран могут закрыть — правка всё равно должна сохраниться. Повторные нажатия
     * до конца перестановки не действуют: они относятся к порядку, которого уже не будет.
     */
    fun swapItems(firstId: String, secondId: String) {
        if (current.swapping != null) return
        update { it.copy(swapping = secondId) }
        orderEdit(finish = { it.copy(swapping = null) }) {
            trips.swapItems(firstId, secondId, roadsAfterSwap(firstId, secondId))
        }
    }

    /**
     * Переносит место в конец другого дня; его время считается по дороге от прежнего последнего.
     * Пока перенос не закончен, новые нажатия для того же места не действуют.
     */
    fun moveItemToDay(id: String, day: Int) {
        if (id in current.movingToDay) return
        update { it.copy(movingToDay = it.movingToDay + id) }
        orderEdit(finish = { it.copy(movingToDay = it.movingToDay - id) }) {
            trips.moveItemToDay(id, day, roadsAfterMove(id, day))
        }
    }

    private fun orderEdit(finish: (TripState) -> TripState, block: suspend () -> Unit) {
        appScope.launchCatching(onError = { e -> update { it.copy(message = e.toUiText()) } }) {
            try {
                orderEdits.withLock { block() }
            } finally {
                update(finish)
            }
        }
    }

    /** Дорога между местами дня после перестановки ([roadsBetween]). */
    private suspend fun roadsAfterSwap(firstId: String, secondId: String): Map<Pair<String, String>, Double> {
        val state = current
        val day = state.dayItems.orEmpty()
        val at = day.indexOfFirst { it.item.id == firstId }
        if (at < 0 || day.getOrNull(at + 1)?.item?.id != secondId) return emptyMap()
        // Без времени начала меняется только порядок: ждать дорогу незачем.
        if (day[at].item.startTime == null && day[at + 1].item.startTime == null) return emptyMap()
        return roadsBetween(state, day.swapped(at), state.day)
    }

    /** Дорога между местами дня [day], когда место [id] встанет в него последним ([roadsBetween]). */
    private suspend fun roadsAfterMove(id: String, day: Int): Map<Pair<String, String>, Double> {
        val state = current
        val moved = state.items.orEmpty().find { it.item.id == id } ?: return emptyMap()
        val places = state.items.orEmpty().filter { it.item.dayIndex == day && it.item.id != id }
        // Время места не изменится: ждать дорогу незачем.
        if (moved.item.startTime == null || places.all { it.item.startTime == null }) return emptyMap()
        return roadsBetween(state, places + moved.copy(item = moved.item.copy(dayIndex = day)), day)
    }

    /**
     * Дорога в секундах между соседними местами [order] дня [day]. Пусто — точной нет: нет сети,
     * сервер не ответил вовремя или посчитал по прямой. Полученный маршрут репозиторий запоминает,
     * и после правки он показывается сразу.
     */
    private suspend fun roadsBetween(
        state: TripState,
        order: List<PlannedItem>,
        day: Int,
    ): Map<Pair<String, String>, Double> {
        val points = state.copy(items = order).routePoints(day)
        if (points.size < 2) return emptyMap()
        val route = withContext(Dispatchers.Default) {
            withTimeoutOrNull(ROAD_WAIT) {
                try {
                    catalog.route(state.profile, points)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }
        if (route == null || route.approximate || route.legs.size != points.size - 1) return emptyMap()
        // Отрезки соединяют только места с координатами; с точкой старта первый ведёт от неё.
        val legs = if (state.dayCities.getOrNull(day)?.start == null) route.legs else route.legs.drop(1)
        return order.filter { it.point() != null }.zipWithNext { from, to -> from.item.id to to.item.id }
            .zip(legs) { pair, leg -> pair to leg.durationS }
            .toMap()
    }

    fun removeItem(id: String) = edit { trips.removeItem(id) }

    fun setItemTime(item: PlannedItem, time: LocalTime?) =
        edit { trips.setItemSchedule(item.item.id, time, item.item.durationMin) }

    /** Меняет время посещения; [shift] — вместе с ним сдвигается начало следующих мест дня. */
    fun setItemDuration(id: String, minutes: Int, shift: Boolean) = edit {
        if (!trips.setItemDuration(id, minutes, shift)) {
            update { it.copy(message = uiText(Res.string.duration_shift_failed)) }
        }
    }

    // --- Карта без сети ---

    /**
     * Сохраняет карту всей поездки в выбранном виде — окрестности каждого города — и маршруты
     * всех её дней для обоих способов передвижения: без сети маршрут уже не построить.
     */
    fun downloadMap(style: MapStyle) {
        val needs = current.mapNeeds
        if (needs.isEmpty()) return
        offlineMapAction {
            offlineMaps.download(tripId, planOfflineAreas(needs) ?: throw OfflineMapTooLargeException(), style)
        }
        saveRoutes()
    }

    private fun saveRoutes() {
        val days = current.run { days.indices.map(::routePoints) }.filter { it.size >= 2 }
        appScope.launch {
            for (points in days) {
                for (profile in TravelProfile.entries) {
                    // Построенный маршрут репозиторий запоминает сам. Не получилось — не беда:
                    // он построится при следующем показе дня с сетью.
                    runCatching { catalog.route(profile, points) }
                }
            }
        }
    }

    /** Докачивает карту и маршруты: приложение могли закрыть раньше, чем сохранилось то и другое. */
    fun resumeMapDownload() {
        offlineMapAction { offlineMaps.resume(tripId) }
        saveRoutes()
    }

    /** Отменяет незаконченную загрузку; карта, сохранённая раньше, остаётся. */
    fun cancelMapDownload() = offlineMapAction { offlineMaps.cancelDownload(tripId) }

    fun removeMap() = offlineMapAction { offlineMaps.remove(tripId) }

    private fun offlineMapAction(action: suspend () -> Unit) {
        appScope.launchCatching(
            onError = { e ->
                val text = if (e is OfflineMapTooLargeException) Res.string.offline_too_large else Res.string.offline_storage_failed
                update { it.copy(message = uiText(text)) }
            },
        ) { action() }
    }

    // --- Заметки и фотографии ---

    fun setDraftText(text: String) = update { it.copy(draftText = limitInput(it.draftText, text, MAX_NOTE_TEXT_LENGTH)) }

    /** Сохраняет новую заметку из черновика вместе с прикреплёнными к нему фотографиями. */
    fun sendDraft() {
        val state = current
        if (!state.canSendDraft) return
        update { it.copy(draftText = "", draftPhotos = emptyList()) }
        edit { trips.saveNote(null, tripId, state.draftText, state.draftPhotos) }
    }

    fun removeDraftPhoto(photo: String) {
        update { it.copy(draftPhotos = it.draftPhotos - photo) }
        discardPhotos(listOf(photo))
    }

    fun startNoteEdit(note: TripNote) =
        update { it.copy(noteEdit = NoteEdit(note.id, note.text, note.photos, original = note.photos)) }

    fun setNoteText(text: String) = update { state ->
        state.copy(noteEdit = state.noteEdit?.let { it.copy(text = limitInput(it.text, text, MAX_NOTE_TEXT_LENGTH)) })
    }

    fun removeNotePhoto(photo: String) {
        val edit = current.noteEdit ?: return
        // Экран мог назвать снимок ещё локальной ссылкой, которую в окне уже сменила серверная.
        val refs = setOf(photo, trips.currentPhoto(photo))
        update { it.copy(noteEdit = edit.copy(photos = edit.photos - refs)) }
        if (refs.all(edit::isNew)) discardPhotos(listOf(photo))
    }

    fun saveNoteEdit() {
        val edit = current.noteEdit ?: return
        update { it.copy(noteEdit = null) }
        edit { trips.saveNote(edit.noteId, tripId, edit.text, edit.photos) }
    }

    /** Закрывает окно правки; снимки, добавленные в нём, стираются — заметке они не достались. */
    fun cancelNoteEdit() {
        val edit = current.noteEdit ?: return
        update { it.copy(noteEdit = null) }
        discardPhotos(edit.photos.filter(edit::isNew))
    }

    fun deleteNote(id: String) = edit { trips.deleteNote(id) }

    /**
     * Готовит выбранные снимки: сжимает, сохраняет в хранилище приложения и прикрепляет
     * к заметке. Лишние сверх предела на заметку стираются.
     *
     * @param temporary исходные файлы временные (снимок с камеры) — после обработки удаляются
     */
    fun importPhotos(files: List<PlatformFile>, temporary: Boolean, target: PhotoTarget) {
        update { it.copy(importingPhotos = true) }
        viewModelScope.launch {
            val saved = files.mapNotNull { file ->
                runCatching { photos.save(compressPhoto(file)) }.getOrNull().also {
                    if (temporary) runCatching { file.delete(mustExist = false) }
                }
            }
            val attached = current.let { if (target == PhotoTarget.Draft) it.draftPhotos else it.noteEdit?.photos }
            // Окно правки могли закрыть, пока снимки обрабатывались: прикреплять уже некуда.
            val kept = if (attached == null) emptyList() else saved.take(MAX_NOTE_PHOTOS - attached.size)
            update { state ->
                val failed = saved.size < files.size
                state.copy(
                    importingPhotos = false,
                    draftPhotos = if (target == PhotoTarget.Draft) state.draftPhotos + kept else state.draftPhotos,
                    noteEdit = if (target == PhotoTarget.Edit) {
                        state.noteEdit?.let { it.copy(photos = it.photos + kept) }
                    } else {
                        state.noteEdit
                    },
                    message = if (failed) uiText(Res.string.notes_photos_partly_failed) else state.message,
                )
            }
            discardPhotos(saved - kept.toSet())
        }
    }

    fun messageShown() = update { it.copy(message = null) }

    /** Стирает с устройства снимки, которые так и не вошли ни в одну заметку. */
    private fun discardPhotos(refs: List<String>) = edit { trips.discardPhotos(refs) }

    private fun edit(block: suspend () -> Unit) {
        launch(onError = { e -> update { it.copy(message = e.toUiText()) } }) { block() }
    }
}
