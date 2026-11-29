package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.userMessage
import com.tripplanner.model.Place
import com.tripplanner.model.Trip
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PlaceViewModel(private val placeId: String) : ViewModel() {
    private val graph = AppGraph.instance

    var place by mutableStateOf<Place?>(null)
        private set
    var categoryName by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)

    /** Текст ошибки, если карточку не удалось получить ни с сервера, ни из сохранённых на устройстве. */
    var loadError by mutableStateOf<String?>(null)
        private set

    /** Номер попытки загрузки: при повторе скелетон и его таймер начинаются заново. */
    var attempt by mutableStateOf(0)
        private set

    val trips = graph.trips.observeTrips().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        load()
    }

    fun load() {
        attempt++
        loadError = null
        viewModelScope.launch {
            try {
                val loaded = graph.catalog.place(placeId)
                place = loaded
                categoryName = runCatching { graph.catalog.categories() }.getOrNull()
                    ?.firstOrNull { it.slug == loaded.category }?.name
            } catch (e: Exception) {
                loadError = e.userMessage()
            }
        }
    }

    fun addToTrip(tripId: String, dayIndex: Int) {
        val current = place ?: return
        viewModelScope.launch {
            graph.trips.addPlace(tripId, current, dayIndex)
            message = "Добавлено в поездку"
        }
    }
}

@Composable
fun PlaceScreen(
    placeId: String,
    tripId: String?,
    dayIndex: Int?,
    onBack: () -> Unit,
    model: PlaceViewModel = viewModel { PlaceViewModel(placeId) },
) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(model.message, snackbar) { model.message = null }
    val place = model.place
    val trips by model.trips.collectAsStateWithLifecycle()
    var choosingTrip by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(place?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (place == null) {
            val error = model.loadError
            SkeletonOrProblem(
                problem = if (error != null) {
                    Problem("Не удалось открыть место", error, "Повторить" to model::load)
                } else {
                    slowLoadingProblem("Место загружается слишком долго", model::load)
                },
                modifier = Modifier.padding(padding),
                resetKey = model.attempt,
            ) { PlaceDetailsSkeleton() }
            return@Scaffold
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            place.imageUrl?.let { url ->
                NetworkImage(
                    url = resolveImageUrl(url),
                    contentDescription = place.name,
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                )
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(place.name, style = MaterialTheme.typography.headlineSmall)

                val subtitle = listOfNotNull(model.categoryName, place.city).joinToString(" · ")
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (tripId != null && dayIndex != null) {
                    Button(onClick = { model.addToTrip(tripId, dayIndex) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Добавить в день ${dayIndex + 1}")
                    }
                } else if (trips.isNotEmpty()) {
                    // Без единой поездки добавлять некуда — кнопка не показывается.
                    Button(onClick = { choosingTrip = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Добавить в поездку")
                    }
                }

                place.description?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }

                Fact("На посещение", formatDuration(place.visitDurationMin))
                place.address?.let { Fact("Адрес", it) }
                place.openingHours?.let { Fact("Часы работы", it) }
                place.phone?.let { Fact("Телефон", it) }
                place.website?.let { LinkFact("Сайт", it) }
                place.wikipediaUrl?.let { LinkFact("Википедия", it) }
            }
            PlannerMap(
                markers = listOf(MapMarker(place.id, place.lat, place.lon)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    if (choosingTrip) {
        TripDayDialog(
            trips = trips.map { it.trip },
            onDismiss = { choosingTrip = false },
            onChosen = { chosenTrip, chosenDay ->
                choosingTrip = false
                model.addToTrip(chosenTrip, chosenDay)
            },
        )
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun LinkFact(label: String, url: String) {
    val uriHandler = LocalUriHandler.current
    Column(Modifier.clickable { runCatching { uriHandler.openUri(url) } }) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Показывается только имя сайта: полный адрес с закодированной кириллицей нечитаем.
        Text(
            url.substringAfter("://").substringBefore("/"),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Выбор поездки, затем дня в ней. Диалог открывается только по просьбе пользователя добавить место. */
@Composable
private fun TripDayDialog(trips: List<Trip>, onDismiss: () -> Unit, onChosen: (tripId: String, dayIndex: Int) -> Unit) {
    var trip by remember { mutableStateOf<Trip?>(null) }
    val chosen = trip
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (chosen == null) "В какую поездку?" else "В какой день?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (chosen == null) {
                    for (candidate in trips) {
                        ListItem(
                            headlineContent = { Text(candidate.title) },
                            supportingContent = {
                                Text(formatDateRange(parseDate(candidate.startDate), parseDate(candidate.endDate)))
                            },
                            modifier = Modifier.clickable { trip = candidate },
                        )
                    }
                } else {
                    tripDays(parseDate(chosen.startDate), parseDate(chosen.endDate)).forEachIndexed { index, date ->
                        ListItem(
                            headlineContent = { Text("День ${index + 1}") },
                            supportingContent = { Text(date.weekdayDayMonth()) },
                            modifier = Modifier.clickable { onChosen(chosen.id, index) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
