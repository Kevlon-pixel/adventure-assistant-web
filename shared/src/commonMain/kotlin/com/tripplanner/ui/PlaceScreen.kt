package com.tripplanner.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.TripRepository
import com.tripplanner.model.Category
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.model.Trip
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_collapse
import com.tripplanner.res.action_read_more
import com.tripplanner.res.catalog_add_to_trip
import com.tripplanner.res.day_number
import com.tripplanner.res.map_open_in
import com.tripplanner.res.place_about
import com.tripplanner.res.place_add_to_day
import com.tripplanner.res.place_added
import com.tripplanner.res.place_address
import com.tripplanner.res.place_details
import com.tripplanner.res.place_failed
import com.tripplanner.res.place_hours
import com.tripplanner.res.place_on_map
import com.tripplanner.res.place_open_in_hint
import com.tripplanner.res.place_phone
import com.tripplanner.res.place_slow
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
    /** Категория места из справочника: её название и группа; null — справочник не загрузился. */
    val category: Category? = null,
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
            // Категория — дополнение: без неё карточка всё равно показывается.
            val category = runCatching { catalog.categories() }.getOrNull()
                ?.firstOrNull { it.slug == loaded.category }
            update { it.copy(category = category) }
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
 * Карточка места. Сверху — фотография, название и короткие сведения одной строкой;
 * ниже описание, справочные сведения и карта — каждая часть на своей плашке.
 * Главное действие — добавить в поездку — закреплено внизу и видно при любой прокрутке.
 *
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
    val scroll = rememberScrollState()
    // Название в шапке появляется, когда крупное название уже уехало вверх.
    val titleInBar by remember { derivedStateOf { scroll.value > TITLE_SCROLL_PX } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (titleInBar && place != null) {
                        Text(place.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { BackButton(onBack) },
            )
        },
        bottomBar = {
            if (place != null) {
                when {
                    tripId != null && dayIndex != null -> AddBar(
                        stringResource(Res.string.place_add_to_day, dayIndex + 1),
                    ) { model.addToTrip(tripId, dayIndex) }
                    // Без единой поездки добавлять некуда — кнопка не показывается.
                    state.trips.isNotEmpty() -> AddBar(stringResource(Res.string.catalog_add_to_trip)) {
                        choosingTrip = true
                    }
                }
            }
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
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scroll)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                place.imageUrl?.let { url ->
                    NetworkImage(
                        url = LocalImageUrls.current.full(url),
                        contentDescription = place.name,
                        modifier = Modifier.fillMaxWidth().height(220.dp).clip(CardShape),
                    )
                }
                Text(place.name, style = MaterialTheme.typography.headlineSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.category?.let { MetaPill(it.knownGroup.icon, it.name) }
                    place.city?.let { MetaPill(Icons.Default.Place, it) }
                    MetaPill(ClockIcon, formatDuration(place.visitDurationMin))
                }
            }

            place.description?.let { text ->
                SettingsGroup(stringResource(Res.string.place_about)) { Description(text) }
            }

            val facts = placeFacts(place)
            if (facts.isNotEmpty()) {
                SettingsGroup(stringResource(Res.string.place_details)) {
                    facts.forEachIndexed { index, fact ->
                        if (index > 0) RowDivider()
                        FactRow(fact)
                    }
                }
            }

            SettingsGroup(stringResource(Res.string.place_on_map)) {
                PlannerMap(
                    markers = listOf(MapMarker(place.id, place.lat, place.lon)),
                    compact = true,
                    modifier = Modifier.fillMaxWidth().height(200.dp),
                )
                SettingsRow(
                    icon = MapIcon,
                    title = stringResource(Res.string.map_open_in),
                    subtitle = stringResource(Res.string.place_open_in_hint),
                    onClick = { choosingMap = true },
                )
            }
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

// Сколько нужно прокрутить, чтобы название появилось в шапке: фотография и само название.
private const val TITLE_SCROLL_PX = 700

/** Закреплённая внизу кнопка главного действия. */
@Composable
private fun AddBar(label: String, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(label, Modifier.padding(start = 8.dp))
        }
    }
}

/** Короткое сведение под названием: значок и одно-два слова. */
@Composable
private fun MetaPill(icon: ImageVector, text: String) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Описание места. Длинное показывается началом и раскрывается по нажатию. */
@Composable
private fun Description(text: String) {
    var expanded by remember { mutableStateOf(false) }
    var overflows by remember { mutableStateOf(false) }
    Column(Modifier.animateContentSize().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = if (expanded) Int.MAX_VALUE else DESCRIPTION_LINES,
            overflow = TextOverflow.Ellipsis,
            // Свёрнутый текст сам сообщает, поместился ли он целиком.
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
        )
        if (overflows || expanded) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(if (expanded) Res.string.action_collapse else Res.string.action_read_more))
            }
        } else {
            Box(Modifier.height(8.dp))
        }
    }
}

private const val DESCRIPTION_LINES = 6

/**
 * Справочное сведение о месте.
 *
 * @property lines значение; несколько строк — например, часы работы по дням
 * @property link адрес, который открывается по нажатию, либо null
 */
private class PlaceFact(val icon: ImageVector, val label: String, val lines: List<String>, val link: String? = null)

/** Сведения, которые у места есть: чего сервер не прислал, того в списке нет. */
@Composable
private fun placeFacts(place: Place): List<PlaceFact> = buildList {
    place.address?.let { add(PlaceFact(Icons.Default.Place, stringResource(Res.string.place_address), listOf(it))) }
    place.openingHours?.let {
        add(PlaceFact(ClockIcon, stringResource(Res.string.place_hours), formatOpeningHours(it)))
    }
    place.phone?.let { phones ->
        for (phone in splitPhones(phones)) {
            add(PlaceFact(Icons.Default.Call, stringResource(Res.string.place_phone), listOf(phone), phoneUri(phone)))
        }
    }
    // Показывается только имя сайта: полный адрес с закодированной кириллицей нечитаем.
    place.website?.let { add(PlaceFact(LinkIcon, stringResource(Res.string.place_website), listOf(siteName(it)), it)) }
    place.wikipediaUrl?.let {
        add(PlaceFact(Icons.Default.Info, stringResource(Res.string.place_wikipedia), listOf(siteName(it)), it))
    }
}

private fun siteName(url: String): String = url.substringAfter("://").substringBefore("/").removePrefix("www.")

@Composable
private fun FactRow(fact: PlaceFact) {
    val uriHandler = LocalUriHandler.current
    val link = fact.link
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (link != null) Modifier.clickable { runCatching { uriHandler.openUri(link) } } else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconBadge(fact.icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                fact.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (line in fact.lines) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (link != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (link != null) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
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
