package com.tripplanner.ui

import androidx.lifecycle.viewModelScope
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.MAX_NOTE_PHOTOS
import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.TripRepository
import com.tripplanner.data.boundsOf
import com.tripplanner.data.compressPhoto
import com.tripplanner.data.withMargin
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.Route
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.model.TripNote
import com.tripplanner.res.Res
import com.tripplanner.res.notes_photos_partly_failed
import com.tripplanner.res.offline_storage_failed
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.launchCatching
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.delete
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Состояние построения маршрута дня. */
sealed interface RouteState {
    /** В дне меньше двух точек с координатами — строить нечего. */
    data object None : RouteState

    data object Loading : RouteState

    data class Ready(val route: Route) : RouteState

    data class Failed(val reason: UiText) : RouteState
}

/**
 * Правка существующей заметки в окне.
 *
 * @property original фотографии заметки до правки: остальные добавлены в этом окне, и если
 *   от них откажутся, их файлы нужно стереть
 */
data class NoteEdit(val noteId: String, val text: String, val photos: List<String>, val original: List<String>) {
    val canSave: Boolean get() = text.isNotBlank() || photos.isNotEmpty()

    fun isNew(photo: String): Boolean = photo !in original
}

/**
 * @property trip null — поездка ещё читается из базы
 * @property missing поездки нет: её удалили здесь или на другом устройстве — экрану пора закрыться
 * @property items, notes null — список ещё читается из базы; пустой — данных действительно нет
 * @property draftText, draftPhotos новая, ещё не отправленная заметка
 * @property importingPhotos true, пока выбранные снимки сжимаются и сохраняются на устройстве
 */
data class TripState(
    val trip: Trip? = null,
    val missing: Boolean = false,
    val items: List<PlannedItem>? = null,
    val notes: List<TripNote>? = null,
    val selectedDay: Int = 0,
    val profile: TravelProfile = TravelProfile.Foot,
    val route: RouteState = RouteState.None,
    val offlineMap: OfflineMapState = OfflineMapState.Unknown,
    val draftText: String = "",
    val draftPhotos: List<String> = emptyList(),
    val noteEdit: NoteEdit? = null,
    val importingPhotos: Boolean = false,
    val message: UiText? = null,
) {
    /** Дни поездки по порядку: индекс — номер дня, которым помечены пункты расписания. */
    val days: List<LocalDate> get() = trip?.let { tripDays(it.startDate, it.endDate) }.orEmpty()

    /** Выбранный день. После сокращения поездки прежнего дня может уже не существовать. */
    val day: Int get() = selectedDay.coerceIn(0, (days.size - 1).coerceAtLeast(0))

    val dayItems: List<PlannedItem>? get() = items?.filter { it.item.dayIndex == day }

    /** Участок, в который попадают все точки всех дней поездки; null — точек с координатами нет. */
    val mapBounds: MapArea? get() = boundsOf(items.orEmpty().mapNotNull { it.point() })

    val canSendDraft: Boolean get() = !importingPhotos && (draftText.isNotBlank() || draftPhotos.isNotEmpty())
    val canAddDraftPhoto: Boolean get() = !importingPhotos && draftPhotos.size < MAX_NOTE_PHOTOS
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
) : StateViewModel<TripState>(TripState()) {

    init {
        viewModelScope.launch {
            trips.observeTrip(tripId).collect { trip -> update { it.copy(trip = trip, missing = trip == null) } }
        }
        viewModelScope.launch { trips.observeItems(tripId).collect { list -> update { it.copy(items = list) } } }
        viewModelScope.launch { trips.observeNotes(tripId).collect { list -> update { it.copy(notes = list) } } }
        viewModelScope.launch { offlineMaps.observe(tripId).collect { map -> update { it.copy(offlineMap = map) } } }
        // Маршрут пересчитывается, когда меняется выбранный день, состав или порядок его точек
        // либо способ передвижения. Правки времени и заметок на маршрут не влияют.
        viewModelScope.launch {
            state.map { it.profile to it.dayItems.orEmpty().mapNotNull { planned -> planned.point() } }
                .distinctUntilChanged()
                .collectLatest { (profile, points) -> buildRoute(profile, points) }
        }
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

    fun selectDay(day: Int) = update { it.copy(selectedDay = day) }

    fun setProfile(profile: TravelProfile) = update { it.copy(profile = profile) }

    /** Экран закрывается сам: удалённая поездка пропадает из базы, и состояние получает missing. */
    fun delete() = edit { trips.deleteTrip(tripId) }

    fun moveItem(id: String, delta: Int) = edit { trips.moveItem(id, delta) }

    fun moveItemToDay(id: String, day: Int) = edit { trips.moveItemToDay(id, day) }

    fun removeItem(id: String) = edit { trips.removeItem(id) }

    fun setItemTime(item: PlannedItem, time: LocalTime?) =
        edit { trips.setItemSchedule(item.item.id, time, item.item.durationMin) }

    // --- Карта без сети ---

    /**
     * Сохраняет карту всей поездки в выбранном виде, с полями вокруг крайних точек, и маршруты
     * всех её дней для обоих способов передвижения: без сети маршрут уже не построить.
     */
    fun downloadMap(style: MapStyle) {
        val area = current.mapBounds?.withMargin() ?: return
        offlineMapAction { offlineMaps.download(tripId, area, style) }
        val days = current.items.orEmpty().groupBy { it.item.dayIndex }.values
            .map { day -> day.mapNotNull { it.point() } }
            .filter { it.size >= 2 }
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

    fun resumeMapDownload() = offlineMapAction { offlineMaps.resume(tripId) }

    fun removeMap() = offlineMapAction { offlineMaps.remove(tripId) }

    private fun offlineMapAction(action: suspend () -> Unit) {
        appScope.launchCatching(
            onError = { update { it.copy(message = uiText(Res.string.offline_storage_failed)) } },
        ) { action() }
    }

    // --- Заметки и фотографии ---

    fun setDraftText(text: String) = update { it.copy(draftText = text) }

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

    fun setNoteText(text: String) = update { it.copy(noteEdit = it.noteEdit?.copy(text = text)) }

    fun removeNotePhoto(photo: String) {
        val edit = current.noteEdit ?: return
        update { it.copy(noteEdit = edit.copy(photos = edit.photos - photo)) }
        if (edit.isNew(photo)) discardPhotos(listOf(photo))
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
    private fun discardPhotos(refs: List<String>) = edit { refs.forEach { photos.delete(it) } }

    private fun edit(block: suspend () -> Unit) {
        launch(onError = { e -> update { it.copy(message = e.toUiText()) } }) { block() }
    }
}
