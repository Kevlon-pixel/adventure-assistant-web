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
import androidx.compose.material3.OutlinedButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.TripRepository
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.model.Trip
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.catalog_add_to_trip
import com.tripplanner.res.day_number
import com.tripplanner.res.map_open_in
import com.tripplanner.res.place_add_to_day
import com.tripplanner.res.place_added
import com.tripplanner.res.place_address
import com.tripplanner.res.place_failed
import com.tripplanner.res.place_hours
import com.tripplanner.res.place_phone
import com.tripplanner.res.place_slow
import com.tripplanner.res.place_visit
import com.tripplanner.res.place_website
import com.tripplanner.res.place_which_day
import com.tripplanner.res.place_which_trip
import com.tripplanner.res.place_wikipedia
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * @property trips поездки пользователя: в одну из них место можно добавить
 */
data class PlaceState(
    val place: Load<Place> = Load(),
    val categoryName: String? = null,
    val trips: List<Trip> = emptyList(),
    val message: UiText? = null,
)

class PlaceViewModel(
    private val placeId: String,
    private val catalog: CatalogRepository,
    private val trips: TripRepository,
) : StateViewModel<PlaceState>(PlaceState()) {

    init {
        viewModelScope.launch {
            trips.observeTrips().collect { list -> update { it.copy(trips = list.map { summary -> summary.trip }) } }
        }
        load()
    }

    fun load() {
        update { it.copy(place = it.place.retry()) }
        launch(onError = { e -> update { it.copy(place = it.place.failed(e.toUiText())) } }) {
            val loaded = catalog.place(placeId)
            update { it.copy(place = it.place.ready(loaded)) }
            // Название категории — дополнение: без него карточка всё равно показывается.
            val name = runCatching { catalog.categories() }.getOrNull()
                ?.firstOrNull { it.slug == loaded.category }?.name
            update { it.copy(categoryName = name) }
        }
    }

    fun addToTrip(tripId: String, dayIndex: Int) {
        val place = current.place.value ?: return
        launch(onError = { e -> update { it.copy(message = e.toUiText()) } }) {
            trips.addPlace(tripId, place, dayIndex)
            update { it.copy(message = uiText(Res.string.place_added)) }
        }
    }

    fun messageShown() = update { it.copy(message = null) }
}

/**
 * @param tripId и [dayIndex] заданы, когда карточку открыли при выборе места для дня
 *   поездки: тогда место добавляется сразу в этот день
 */
@Composable
fun PlaceScreen(
    placeId: String,
    tripId: String?,
    dayIndex: Int?,
    onBack: () -> Unit,
    model: PlaceViewModel = viewModel { with(AppGraph.instance) { PlaceViewModel(placeId, catalog, trips) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    val place = state.place.value
    var choosingTrip by remember { mutableStateOf(false) }
    var choosingMap by remember { mutableStateOf(false) }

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
            SkeletonOrProblem(
                problem = state.place.problem(Res.string.place_slow, Res.string.place_failed, model::load),
                modifier = Modifier.padding(padding),
                resetKey = state.place.attempt,
            ) { PlaceDetailsSkeleton() }
            return@Scaffold
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            place.imageUrl?.let { url ->
                NetworkImage(
                    url = LocalImageUrls.current.full(url),
                    contentDescription = place.name,
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                )
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(place.name, style = MaterialTheme.typography.headlineSmall)

                val subtitle = listOfNotNull(state.categoryName, place.city).joinToString(" · ")
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (tripId != null && dayIndex != null) {
                    Button(onClick = { model.addToTrip(tripId, dayIndex) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(Res.string.place_add_to_day, dayIndex + 1))
                    }
                } else if (state.trips.isNotEmpty()) {
                    // Без единой поездки добавлять некуда — кнопка не показывается.
                    Button(onClick = { choosingTrip = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(Res.string.catalog_add_to_trip))
                    }
                }

                place.description?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }

                Fact(stringResource(Res.string.place_visit), formatDuration(place.visitDurationMin))
                place.address?.let { Fact(stringResource(Res.string.place_address), it) }
                place.openingHours?.let { Fact(stringResource(Res.string.place_hours), it) }
                place.phone?.let { Fact(stringResource(Res.string.place_phone), it) }
                place.website?.let { LinkFact(stringResource(Res.string.place_website), it) }
                place.wikipediaUrl?.let { LinkFact(stringResource(Res.string.place_wikipedia), it) }
            }
            PlannerMap(
                markers = listOf(MapMarker(place.id, place.lat, place.lon)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            OutlinedButton(
                onClick = { choosingMap = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Text(stringResource(Res.string.map_open_in))
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (choosingMap && place != null) {
        ExternalMapsDialog(GeoPoint(place.lat, place.lon), onDismiss = { choosingMap = false })
    }
    if (choosingTrip) {
        TripDayDialog(
            trips = state.trips,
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
        title = {
            Text(stringResource(if (chosen == null) Res.string.place_which_trip else Res.string.place_which_day))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (chosen == null) {
                    for (candidate in trips) {
                        ListItem(
                            headlineContent = { Text(candidate.title) },
                            colors = dialogListItemColors(),
                            supportingContent = { Text(formatDateRange(candidate.startDate, candidate.endDate)) },
                            modifier = Modifier.clickable { trip = candidate },
                        )
                    }
                } else {
                    tripDays(chosen.startDate, chosen.endDate).forEachIndexed { index, date ->
                        ListItem(
                            headlineContent = { Text(stringResource(Res.string.day_number, index + 1)) },
                            colors = dialogListItemColors(),
                            supportingContent = { Text(date.weekdayDayMonth()) },
                            modifier = Modifier.clickable { onChosen(chosen.id, index) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}
