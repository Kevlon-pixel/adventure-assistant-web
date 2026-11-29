package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedAssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.MAX_NOTE_PHOTOS
import com.tripplanner.data.MapArea
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.boundsOf
import com.tripplanner.data.compressPhoto
import com.tripplanner.data.userMessage
import com.tripplanner.data.withMargin
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.Route
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.model.TripNote
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.delete
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** Состояние построения маршрута дня. */
sealed interface RouteState {
    /** В дне меньше двух точек с координатами — строить нечего. */
    data object None : RouteState

    data object Loading : RouteState

    data class Ready(val route: Route) : RouteState

    data class Failed(val message: String) : RouteState
}

class TripViewModel(private val tripId: String) : ViewModel() {
    private val graph = AppGraph.instance

    /** Пока поездка читается из базы — Loading; если её нет (удалена) — Missing. */
    sealed interface TripState {
        data object Loading : TripState

        data object Missing : TripState

        data class Loaded(val trip: Trip) : TripState
    }

    val trip = graph.trips.observeTrip(tripId)
        .map { if (it == null) TripState.Missing else TripState.Loaded(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TripState.Loading)
    // null — список ещё читается из базы; пустой список — данных действительно нет.
    val items: StateFlow<List<PlannedItem>?> = graph.trips.observeItems(tripId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val notes: StateFlow<List<TripNote>?> = graph.trips.observeNotes(tripId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val selectedDay = MutableStateFlow(0)
    val profile = MutableStateFlow(TravelProfile.Foot)

    var routeState by mutableStateOf<RouteState>(RouteState.None)
        private set

    init {
        // Маршрут пересчитывается, когда меняется выбранный день, состав или порядок его точек
        // либо способ передвижения. Правки времени и заметок на маршрут не влияют.
        viewModelScope.launch {
            combine(items, selectedDay, profile) { all, day, mode ->
                val points = all.orEmpty().filter { it.item.dayIndex == day }.mapNotNull { it.point() }
                mode to points
            }.distinctUntilChanged().collectLatest { (mode, points) ->
                if (points.size < 2) {
                    routeState = RouteState.None
                    return@collectLatest
                }
                routeState = RouteState.Loading
                routeState = try {
                    RouteState.Ready(graph.catalog.route(mode, points))
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    RouteState.Failed(e.userMessage())
                }
            }
        }
    }

    // --- Карта без сети ---

    /** Участок, в который попадают все точки всех дней поездки; null — точек с координатами нет. */
    val mapBounds: StateFlow<MapArea?> = items
        .map { all -> boundsOf(all.orEmpty().mapNotNull { it.point() }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val offlineMap: StateFlow<OfflineMapState> = graph.offlineMaps.observe(tripId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OfflineMapState.Unknown)

    /**
     * Сохраняет карту всей поездки, с полями вокруг крайних точек, и маршруты всех её дней
     * для обоих способов передвижения: без сети маршрут уже не построить.
     */
    fun downloadMap() {
        val area = mapBounds.value?.withMargin() ?: return
        offlineMapAction { graph.offlineMaps.download(tripId, area) }
        val days = items.value.orEmpty().groupBy { it.item.dayIndex }.values
            .map { day -> day.mapNotNull { it.point() } }
            .filter { it.size >= 2 }
        graph.scope.launch {
            for (points in days) {
                for (mode in TravelProfile.entries) {
                    // Построенный маршрут репозиторий запоминает сам. Не получилось — не беда:
                    // он построится при следующем показе дня с сетью.
                    runCatching { graph.catalog.route(mode, points) }
                }
            }
        }
    }

    fun resumeMapDownload() = offlineMapAction { graph.offlineMaps.resume(tripId) }

    fun removeMap() = offlineMapAction { graph.offlineMaps.remove(tripId) }

    // Загрузка не привязана к экрану: начатая, она продолжается и после ухода с него.
    private fun offlineMapAction(block: suspend () -> Unit) {
        graph.scope.launch {
            try {
                block()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = "Не удалось обратиться к хранилищу карт"
            }
        }
    }

    /** Экран закрывается сам: удалённая поездка пропадает из базы, и состояние становится Missing. */
    fun delete() = edit { graph.trips.deleteTrip(tripId) }

    fun moveItem(id: String, delta: Int) = edit { graph.trips.moveItem(id, delta) }

    fun moveItemToDay(id: String, day: Int) = edit { graph.trips.moveItemToDay(id, day) }

    fun removeItem(id: String) = edit { graph.trips.removeItem(id) }

    fun setItemTime(item: PlannedItem, time: String?) =
        edit { graph.trips.setItemSchedule(item.item.id, time, item.item.durationMin) }

    // --- Заметки и фотографии ---

    /** Фотографии, прикреплённые к ещё не отправленной новой заметке. */
    var draftPhotos by mutableStateOf<List<String>>(emptyList())
        private set

    /** true, пока выбранные снимки сжимаются и сохраняются на устройстве. */
    var importingPhotos by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    /**
     * Готовит выбранные снимки: сжимает, сохраняет в хранилище приложения и передаёт ссылки.
     *
     * @param temporary исходные файлы временные (снимок с камеры) — после обработки удаляются
     */
    fun importPhotos(files: List<PlatformFile>, temporary: Boolean, onImported: (List<String>) -> Unit) {
        viewModelScope.launch {
            importingPhotos = true
            val refs = files.mapNotNull { file ->
                runCatching { graph.photos.save(compressPhoto(file)) }.getOrNull().also {
                    if (temporary) runCatching { file.delete(mustExist = false) }
                }
            }
            importingPhotos = false
            if (refs.size < files.size) message = "Не удалось добавить часть фотографий"
            onImported(refs)
        }
    }

    fun addDraftPhotos(refs: List<String>) {
        draftPhotos = (draftPhotos + refs).take(MAX_NOTE_PHOTOS)
        discardPhotos(refs - draftPhotos.toSet())
    }

    fun removeDraftPhoto(ref: String) {
        draftPhotos = draftPhotos - ref
        discardPhotos(listOf(ref))
    }

    /** Стирает с устройства снимки, которые так и не вошли ни в одну заметку. */
    fun discardPhotos(refs: List<String>) = edit { refs.forEach { graph.photos.delete(it) } }

    /** Сохраняет новую заметку из черновика вместе с прикреплёнными к нему фотографиями. */
    fun sendDraft(text: String) {
        val photos = draftPhotos
        draftPhotos = emptyList()
        saveNote(null, text, photos)
    }

    fun saveNote(id: String?, text: String, photos: List<String>) =
        edit { graph.trips.saveNote(id, tripId, text, photos) }

    fun deleteNote(id: String) = edit { graph.trips.deleteNote(id) }

    private fun edit(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}

private fun PlannedItem.point(): GeoPoint? {
    val lat = lat
    val lon = lon
    return if (lat != null && lon != null) GeoPoint(lat, lon) else null
}

private enum class TripTab(val title: String) {
    Plan("План"),
    Map("Карта"),
    Notes("Заметки"),
}

@Composable
fun TripScreen(
    tripId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onAddPlace: (dayIndex: Int) -> Unit,
    onOpenPlace: (String) -> Unit,
    model: TripViewModel = viewModel { TripViewModel(tripId) },
) {
    val tripState by model.trip.collectAsStateWithLifecycle()
    val items by model.items.collectAsStateWithLifecycle()
    val notes by model.notes.collectAsStateWithLifecycle()
    val selectedDay by model.selectedDay.collectAsStateWithLifecycle()
    val profile by model.profile.collectAsStateWithLifecycle()
    val mapBounds by model.mapBounds.collectAsStateWithLifecycle()
    val offlineMap by model.offlineMap.collectAsStateWithLifecycle()
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var confirmingDelete by remember { mutableStateOf(false) }

    val trip = (tripState as? TripViewModel.TripState.Loaded)?.trip
    // Поездку удалили (здесь или на другом устройстве) — экран закрывается.
    LaunchedEffect(tripState) {
        if (tripState is TripViewModel.TripState.Missing) onBack()
    }

    val snackbar = remember { SnackbarHostState() }
    MessageEffect(model.message, snackbar) { model.message = null }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(trip?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (trip != null) {
                        IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Изменить") }
                        IconButton(onClick = { confirmingDelete = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Удалить поездку")
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (trip == null) {
            SkeletonOrProblem(
                problem = Problem("Не удалось прочитать поездку", "Вернитесь назад и откройте её снова"),
                modifier = Modifier.padding(padding),
            ) { PlannedItemsSkeleton() }
            return@Scaffold
        }
        val days = remember(trip.startDate, trip.endDate) {
            tripDays(parseDate(trip.startDate), parseDate(trip.endDate))
        }
        // После сокращения поездки выбранного дня может уже не существовать.
        val day = selectedDay.coerceIn(0, days.lastIndex)
        LaunchedEffect(day) { model.selectedDay.value = day }
        val dayItems = remember(items, day) { items?.filter { it.item.dayIndex == day } }
        val tab = TripTab.entries[tabIndex]

        Column(Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = tabIndex) {
                TripTab.entries.forEachIndexed { index, item ->
                    Tab(selected = index == tabIndex, onClick = { tabIndex = index }, text = { Text(item.title) })
                }
            }
            // Заметки относятся ко всей поездке, поэтому календарь дней над ними не показывается.
            if (tab != TripTab.Notes) {
                DayStrip(days, day, onSelect = { model.selectedDay.value = it })
            }
            when (tab) {
                TripTab.Plan -> PlanTab(
                    items = dayItems,
                    days = days,
                    routeState = model.routeState,
                    onAddPlace = { onAddPlace(day) },
                    onOpenPlace = onOpenPlace,
                    model = model,
                )
                TripTab.Map -> MapTab(
                    items = dayItems.orEmpty(),
                    routeState = model.routeState,
                    profile = profile,
                    onProfile = { model.profile.value = it },
                    onOpenPlace = onOpenPlace,
                    offlineMap = offlineMap,
                    tripBounds = mapBounds,
                    model = model,
                )
                TripTab.Notes -> NotesTab(notes, model)
            }
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Удалить поездку?") },
            text = { Text("План, заметки и расписание будут удалены на всех устройствах.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmingDelete = false
                    model.delete()
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Отмена") } },
        )
    }
}

/** Календарь поездки: лента дней, выбранный день определяет содержимое плана и карты. */
@Composable
private fun DayStrip(days: List<LocalDate>, selected: Int, onSelect: (Int) -> Unit) {
    PrimaryScrollableTabRow(selectedTabIndex = selected, edgePadding = 8.dp) {
        days.forEachIndexed { index, date ->
            Tab(
                selected = index == selected,
                onClick = { onSelect(index) },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("День ${index + 1}")
                        Text(date.weekdayDayMonth(), style = MaterialTheme.typography.labelSmall)
                    }
                },
            )
        }
    }
}

// --- План дня ---

@Composable
private fun PlannedItemsSkeleton() {
    Column {
        repeat(3) {
            PlannedItemSkeleton()
            HorizontalDivider()
        }
    }
}

/** [items] == null — пункты ещё читаются из базы. */
@Composable
private fun PlanTab(
    items: List<PlannedItem>?,
    days: List<LocalDate>,
    routeState: RouteState,
    onAddPlace: () -> Unit,
    onOpenPlace: (String) -> Unit,
    model: TripViewModel,
) {
    var timeFor by remember { mutableStateOf<PlannedItem?>(null) }
    var dayFor by remember { mutableStateOf<PlannedItem?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        when (routeState) {
            is RouteState.Ready -> item(key = "route-summary") {
                val route = routeState.route
                Text(
                    "Дорога за день: ${formatDistance(route.distanceM)}, ${formatDurationSeconds(route.durationS)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            // Маршрут считается — на месте строки с итогом переливается заготовка.
            RouteState.Loading -> item(key = "route-summary") {
                Skeleton(Modifier.padding(horizontal = 16.dp, vertical = 15.dp)) { BoneLine(0.55f) }
            }
            is RouteState.Failed, RouteState.None -> Unit
        }
        if (items.isNullOrEmpty()) {
            // Пункты ещё читаются из базы либо на этот день ничего не запланировано.
            item(key = "empty") {
                SkeletonOrProblem(
                    problem = if (items == null) {
                        Problem("Не удалось прочитать план", "Вернитесь назад и откройте поездку снова")
                    } else {
                        Problem("На этот день ничего не запланировано", "Добавьте место кнопкой ниже")
                    },
                ) { PlannedItemsSkeleton() }
            }
        }
        val shown = items.orEmpty()
        // Отрезки маршрута идут между точками с координатами. Сопоставить их с пунктами по номеру
        // можно, только если координаты есть у каждого пункта дня.
        val legs = (routeState as? RouteState.Ready)?.route?.legs?.takeIf { shown.all { it.lat != null } }
        itemsIndexed(shown, key = { _, planned -> planned.item.id }) { index, planned ->
            val leg = legs?.getOrNull(index - 1)
            PlannedItemRow(
                number = index + 1,
                planned = planned,
                travelHint = leg?.let { "${formatDurationSeconds(it.durationS)} в пути" },
                canMoveUp = index > 0,
                canMoveDown = index < shown.lastIndex,
                canChangeDay = days.size > 1,
                onClick = { planned.place?.let { onOpenPlace(it.id) } },
                onMove = { delta -> model.moveItem(planned.item.id, delta) },
                onTime = { timeFor = planned },
                onDay = { dayFor = planned },
                onRemove = { model.removeItem(planned.item.id) },
            )
            HorizontalDivider()
        }
        item(key = "add") {
            Button(onClick = onAddPlace, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Icon(Icons.Default.Add, contentDescription = null)
                Text("Добавить место", Modifier.padding(start = 8.dp))
            }
        }
    }

    timeFor?.let { planned ->
        TimeDialog(
            initial = planned.item.startTime,
            onDismiss = { timeFor = null },
            onConfirm = { time ->
                model.setItemTime(planned, time)
                timeFor = null
            },
        )
    }
    dayFor?.let { planned ->
        AlertDialog(
            onDismissRequest = { dayFor = null },
            title = { Text("Перенести на день") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    days.forEachIndexed { index, date ->
                        if (index != planned.item.dayIndex) {
                            ListItem(
                                headlineContent = { Text("День ${index + 1}") },
                                supportingContent = { Text(date.weekdayDayMonth()) },
                                modifier = Modifier.clickable {
                                    model.moveItemToDay(planned.item.id, index)
                                    dayFor = null
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { dayFor = null }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun PlannedItemRow(
    number: Int,
    planned: PlannedItem,
    travelHint: String?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canChangeDay: Boolean,
    onClick: () -> Unit,
    onMove: (Int) -> Unit,
    onTime: () -> Unit,
    onDay: () -> Unit,
    onRemove: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text("$number", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            planned.title?.let {
                Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val schedule = listOfNotNull(
                planned.item.startTime?.let(::formatTime),
                planned.item.durationMin?.let(::formatDuration),
            ).joinToString(" · ")
            if (schedule.isNotEmpty()) {
                Text(schedule, style = MaterialTheme.typography.bodyMedium)
            }
            travelHint?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row {
            IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Выше")
            }
            IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Ниже")
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Действия")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Время начала") },
                        onClick = {
                            menuOpen = false
                            onTime()
                        },
                    )
                    if (canChangeDay) {
                        DropdownMenuItem(
                            text = { Text("Перенести на другой день") },
                            onClick = {
                                menuOpen = false
                                onDay()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Убрать из поездки") },
                        onClick = {
                            menuOpen = false
                            onRemove()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TimeDialog(initial: String?, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    val parts = initial?.split(":")?.mapNotNull { it.toIntOrNull() }
    val state = rememberTimePickerState(
        initialHour = parts?.getOrNull(0) ?: 10,
        initialMinute = parts?.getOrNull(1) ?: 0,
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Время начала") },
        text = { TimePicker(state) },
        confirmButton = {
            TextButton(onClick = {
                val hour = state.hour.toString().padStart(2, '0')
                val minute = state.minute.toString().padStart(2, '0')
                onConfirm("$hour:$minute:00")
            }) { Text("Готово") }
        },
        dismissButton = {
            Row {
                if (initial != null) {
                    TextButton(onClick = { onConfirm(null) }) { Text("Сбросить") }
                }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        },
    )
}

// --- Карта дня ---

@Composable
private fun MapTab(
    items: List<PlannedItem>,
    routeState: RouteState,
    profile: TravelProfile,
    onProfile: (TravelProfile) -> Unit,
    onOpenPlace: (String) -> Unit,
    offlineMap: OfflineMapState,
    tripBounds: MapArea?,
    model: TripViewModel,
) {
    val markers = remember(items) {
        items.mapIndexedNotNull { index, planned ->
            val lat = planned.lat
            val lon = planned.lon
            if (lat != null && lon != null) {
                // Идентификатор маркера — id места: по нажатию открывается его карточка.
                MapMarker(planned.place?.id ?: planned.item.id, lat, lon, label = "${index + 1}")
            } else {
                null
            }
        }
    }
    val placeIds = remember(items) { items.mapNotNull { it.place?.id }.toSet() }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (option in TravelProfile.entries) {
                FilterChip(
                    selected = option == profile,
                    onClick = { onProfile(option) },
                    label = { Text(option.title) },
                )
            }
            when (routeState) {
                is RouteState.Ready -> Text(
                    buildString {
                        append(formatDistance(routeState.route.distanceM))
                        append(" · ")
                        append(formatDurationSeconds(routeState.route.durationS))
                        // Сервер остался без маршрутизатора и соединил точки отрезками.
                        if (routeState.route.approximate) append(" · по прямой")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                is RouteState.Failed -> Text(
                    routeState.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                RouteState.Loading -> Skeleton { Bone(Modifier.width(120.dp).height(14.dp)) }
                RouteState.None -> Unit
            }
        }
        Box(Modifier.fillMaxSize()) {
            PlannerMap(
                markers = markers,
                route = (routeState as? RouteState.Ready)?.route?.geometry?.coordinates,
                modifier = Modifier.fillMaxSize(),
                onMarkerClick = { id -> if (id in placeIds) onOpenPlace(id) },
            )
            // Пока в поездке нет ни одной точки с координатами, сохранять нечего.
            if (tripBounds != null) {
                OfflineMapControl(
                    state = offlineMap,
                    tripBounds = tripBounds,
                    model = model,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 4.dp),
                )
            }
        }
    }
}

/** Поверх карты: сохранить карту поездки для работы без сети, ход загрузки, удаление. */
@Composable
private fun OfflineMapControl(
    state: OfflineMapState,
    tripBounds: MapArea,
    model: TripViewModel,
    modifier: Modifier = Modifier,
) {
    var confirmingRemoval by remember { mutableStateOf(false) }

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        when (state) {
            OfflineMapState.Unknown -> Unit
            OfflineMapState.NotSaved -> ElevatedAssistChip(
                onClick = model::downloadMap,
                label = { Text("Скачать карту") },
                leadingIcon = { Icon(DownloadIcon, contentDescription = null, Modifier.size(18.dp)) },
            )
            is OfflineMapState.Downloading -> ElevatedAssistChip(
                onClick = { confirmingRemoval = true },
                label = { Text("Загрузка карты · ${(state.fraction * 100).toInt()} %") },
                leadingIcon = {
                    CircularProgressIndicator(
                        progress = { state.fraction },
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                },
                trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Отменить", Modifier.size(18.dp)) },
            )
            is OfflineMapState.Paused -> ElevatedAssistChip(
                onClick = model::resumeMapDownload,
                label = { Text("Продолжить загрузку · ${(state.fraction * 100).toInt()} %") },
                leadingIcon = { Icon(DownloadIcon, contentDescription = null, Modifier.size(18.dp)) },
            )
            is OfflineMapState.Saved -> {
                ElevatedAssistChip(
                    onClick = { confirmingRemoval = true },
                    label = { Text("Карта сохранена · ${formatBytes(state.bytes)}") },
                    leadingIcon = { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp)) },
                )
                // В поездку добавили место за границей сохранённого участка.
                if (!state.area.contains(tripBounds)) {
                    ElevatedAssistChip(
                        onClick = model::downloadMap,
                        label = { Text("Обновить") },
                        leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null, Modifier.size(18.dp)) },
                    )
                }
            }
            OfflineMapState.Failed -> ElevatedAssistChip(
                onClick = model::resumeMapDownload,
                label = { Text("Карта не скачалась · повторить") },
                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null, Modifier.size(18.dp)) },
            )
        }
    }

    if (confirmingRemoval) {
        val downloading = state is OfflineMapState.Downloading
        AlertDialog(
            onDismissRequest = { confirmingRemoval = false },
            title = { Text(if (downloading) "Отменить загрузку карты?" else "Удалить сохранённую карту?") },
            text = { Text("Без сети карта этой поездки будет видна только на уже просмотренных участках.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmingRemoval = false
                    model.removeMap()
                }) { Text(if (downloading) "Отменить загрузку" else "Удалить") }
            },
            dismissButton = { TextButton(onClick = { confirmingRemoval = false }) { Text("Назад") } },
        )
    }
}

// --- Заметки ---

@Composable
private fun NotesTab(notes: List<TripNote>?, model: TripViewModel) {
    var draft by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<TripNote?>(null) }
    var viewing by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (notes.isNullOrEmpty()) {
                // Заметки ещё читаются из базы либо их пока нет.
                item(key = "empty") {
                    SkeletonOrProblem(
                        problem = if (notes == null) {
                            Problem("Не удалось прочитать заметки", "Вернитесь назад и откройте поездку снова")
                        } else {
                            Problem("Заметок пока нет", "Запишите первую в поле внизу")
                        },
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            repeat(2) { NoteSkeleton() }
                        }
                    }
                }
            }
            items(notes.orEmpty(), key = { it.id }) { note ->
                NoteCard(
                    note = note,
                    onEdit = { editing = note },
                    onDelete = { model.deleteNote(note.id) },
                    onPhoto = { viewing = it },
                )
            }
        }

        // Новая заметка: прикреплённые снимки, затем кнопки фото, текст и отправка.
        if (model.draftPhotos.isNotEmpty() || (model.importingPhotos && editing == null)) {
            PhotoStrip(
                photos = model.draftPhotos,
                size = 64.dp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                onClick = { viewing = it },
                onRemove = model::removeDraftPhoto,
                loading = model.importingPhotos,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhotoButtons(enabled = !model.importingPhotos && model.draftPhotos.size < MAX_NOTE_PHOTOS) { files, fromCamera ->
                model.importPhotos(files, temporary = fromCamera, onImported = model::addDraftPhotos)
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("Новая заметка") },
                maxLines = 4,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    model.sendDraft(draft)
                    draft = ""
                },
                // Заметка может состоять из одних фотографий.
                enabled = !model.importingPhotos && (draft.isNotBlank() || model.draftPhotos.isNotEmpty()),
            ) {
                Icon(Icons.Default.Add, contentDescription = "Добавить заметку")
            }
        }
    }

    editing?.let { note ->
        NoteEditDialog(note, model, onViewPhoto = { viewing = it }, onClose = { editing = null })
    }
    viewing?.let { photo -> PhotoViewer(photo, onDismiss = { viewing = null }) }
}

@Composable
private fun NoteCard(note: TripNote, onEdit: () -> Unit, onDelete: () -> Unit, onPhoto: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = if (note.photos.isNotEmpty()) 12.dp else 0.dp)) {
            Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
                // У заметки из одних фотографий текста нет — место под него не занимается.
                if (note.text.isNotBlank()) {
                    Text(note.text, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Изменить заметку")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Удалить заметку")
                }
            }
            if (note.photos.isNotEmpty()) {
                PhotoStrip(
                    photos = note.photos,
                    size = 96.dp,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    onClick = onPhoto,
                )
            }
        }
    }
}

@Composable
private fun NoteEditDialog(note: TripNote, model: TripViewModel, onViewPhoto: (String) -> Unit, onClose: () -> Unit) {
    var text by remember(note.id) { mutableStateOf(note.text) }
    var photos by remember(note.id) { mutableStateOf(note.photos) }

    // Снимки, добавленные в этом окне и ещё не принадлежащие заметке: если от них
    // отказались, их файлы нужно стереть.
    fun isNew(photo: String) = photo !in note.photos

    fun cancel() {
        model.discardPhotos(photos.filter(::isNew))
        onClose()
    }

    AlertDialog(
        onDismissRequest = ::cancel,
        title = { Text("Заметка") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 3)
                if (photos.isNotEmpty() || model.importingPhotos) {
                    PhotoStrip(
                        photos = photos,
                        size = 64.dp,
                        onClick = onViewPhoto,
                        onRemove = { photo ->
                            photos = photos - photo
                            if (isNew(photo)) model.discardPhotos(listOf(photo))
                        },
                        loading = model.importingPhotos,
                    )
                }
                Row {
                    PhotoButtons(enabled = !model.importingPhotos && photos.size < MAX_NOTE_PHOTOS) { files, fromCamera ->
                        model.importPhotos(files, temporary = fromCamera) { added ->
                            val kept = added.take(MAX_NOTE_PHOTOS - photos.size)
                            photos = photos + kept
                            model.discardPhotos(added - kept.toSet())
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    model.saveNote(note.id, text, photos)
                    onClose()
                },
                enabled = !model.importingPhotos && (text.isNotBlank() || photos.isNotEmpty()),
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = ::cancel) { Text("Отмена") } },
    )
}
