package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_delete
import com.tripplanner.res.day_number
import com.tripplanner.res.plan_tab_add
import com.tripplanner.res.trip_actions
import com.tripplanner.res.trip_delete
import com.tripplanner.res.trip_delete_text
import com.tripplanner.res.trip_delete_title
import com.tripplanner.res.trip_edit
import com.tripplanner.res.trip_edit_read_failed
import com.tripplanner.res.trip_edit_read_failed_hint
import com.tripplanner.res.trip_tab_map
import com.tripplanner.res.trip_tab_notes
import com.tripplanner.res.trip_tab_plan
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class TripTab(val title: StringResource) {
    Plan(Res.string.trip_tab_plan),
    Map(Res.string.trip_tab_map),
    Notes(Res.string.trip_tab_notes),
}

/**
 * Экран поездки. В шапке — название, даты и города; редкие действия (изменить, удалить) убраны в меню.
 * Ниже переключатель разделов и лента дней; у плана главное действие закреплено внизу.
 */
@Composable
fun TripScreen(
    tripId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onAddPlace: (dayIndex: Int) -> Unit,
    onOpenPlace: (String) -> Unit,
    model: TripViewModel = viewModel {
        with(AppGraph.instance) { TripViewModel(tripId, trips, catalog, photos, offlineMaps, scope) }
    },
) {
    val state by model.state.collectAsStateWithLifecycle()
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    // Поездку удалили (здесь или на другом устройстве) — экран закрывается.
    LaunchedEffect(state.missing) { if (state.missing) onBack() }

    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    val trip = state.trip
    val tab = TripTab.entries[tabIndex]
    val dayCities = state.dayCities.map { it.name }
    // Город, занявший несколько дней подряд, называется один раз.
    val cities = dayCities.filterIndexed { index, name -> index == 0 || name != dayCities[index - 1] }
    val captionStyle = MaterialTheme.typography.bodySmall
    val captionHeight = with(LocalDensity.current) { captionStyle.lineHeight.toDp() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    if (trip != null) {
                        Column {
                            Text(trip.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                formatDateRange(trip.startDate, trip.endDate),
                                style = captionStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (cities.isNotEmpty()) {
                                Text(
                                    cities.joinToString(" – "),
                                    style = captionStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
                // Строка с городами в обычную высоту шапки не помещается.
                expandedHeight = TopAppBarDefaults.TopAppBarExpandedHeight + if (cities.isEmpty()) 0.dp else captionHeight,
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (trip != null) {
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = stringResource(Res.string.trip_actions))
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.trip_edit)) },
                                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        onEdit()
                                    },
                                )
                                val danger = MaterialTheme.colorScheme.error
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.trip_delete), color = danger) },
                                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = danger) },
                                    onClick = {
                                        menuOpen = false
                                        confirmingDelete = true
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            // Добавить место — главное действие плана; на карте и в заметках его нет.
            if (trip != null && tab == TripTab.Plan) {
                PinnedActionBar(stringResource(Res.string.plan_tab_add)) { onAddPlace(state.day) }
            }
        },
    ) { padding ->
        if (trip == null) {
            SkeletonOrProblem(
                problem = Problem(
                    stringResource(Res.string.trip_edit_read_failed),
                    stringResource(Res.string.trip_edit_read_failed_hint),
                ),
                modifier = Modifier.padding(padding),
            ) { PlannedItemsSkeleton() }
            return@Scaffold
        }

        Column(Modifier.fillMaxSize().padding(padding)) {
            val titles = TripTab.entries.map { stringResource(it.title) }
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            ) {
                TripTab.entries.forEachIndexed { index, item ->
                    SegmentedButton(
                        selected = index == tabIndex,
                        onClick = { tabIndex = index },
                        shape = SegmentedButtonDefaults.itemShape(index, TripTab.entries.size),
                        // Галочка у выбранного сдвигала бы подпись — выбор и так виден по заливке.
                        icon = {},
                    ) {
                        Text(titles[index], Modifier.keepWordsWhole(titles))
                    }
                }
            }
            // Заметки относятся ко всей поездке, поэтому календарь дней над ними не показывается.
            if (tab != TripTab.Notes) {
                DayStrip(state.days, dayCities, state.day, onSelect = model::selectDay)
            }
            when (tab) {
                TripTab.Plan -> PlanTab(state, model, onOpenPlace = onOpenPlace)
                TripTab.Map -> MapTab(state, model, onOpenPlace)
                TripTab.Notes -> NotesTab(state, model)
            }
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(Res.string.trip_delete_title)) },
            text = { Text(stringResource(Res.string.trip_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingDelete = false
                    model.delete()
                }) { Text(stringResource(Res.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text(stringResource(Res.string.action_cancel)) }
            },
        )
    }
}

/**
 * Календарь поездки: лента дней, выбранный день определяет содержимое плана и карты.
 *
 * @param cities город каждого дня; пусто — города у поездки не указаны
 */
@Composable
private fun DayStrip(days: List<LocalDate>, cities: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val listState = rememberLazyListState()
    // Выбранный день должен быть виден, даже если он далеко в ленте.
    LaunchedEffect(selected, days.size) {
        if (selected in days.indices) listState.animateScrollToItem(selected)
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 8.dp),
    ) {
        itemsIndexed(days) { index, date ->
            val chosen = index == selected
            val colors = MaterialTheme.colorScheme
            Surface(
                onClick = { onSelect(index) },
                shape = RoundedCornerShape(16.dp),
                color = if (chosen) colors.primary else colors.surfaceContainerLow,
                contentColor = if (chosen) colors.onPrimary else colors.onSurface,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(Res.string.day_number, index + 1), style = MaterialTheme.typography.labelLarge)
                    Text(
                        date.weekdayDayMonth(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (chosen) colors.onPrimary.copy(alpha = 0.85f) else colors.onSurfaceVariant,
                    )
                    cities.getOrNull(index)?.let { city ->
                        Text(
                            city,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 112.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlannedItemsSkeleton() {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(3) { PlannedItemSkeleton() }
    }
}
