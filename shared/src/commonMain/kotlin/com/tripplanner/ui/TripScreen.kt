package com.tripplanner.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_delete
import com.tripplanner.res.day_number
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
    // Поездку удалили (здесь или на другом устройстве) — экран закрывается.
    LaunchedEffect(state.missing) { if (state.missing) onBack() }

    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    val trip = state.trip

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(trip?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (trip != null) {
                        IconButton(onClick = onEdit) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(Res.string.trip_edit))
                        }
                        IconButton(onClick = { confirmingDelete = true }) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(Res.string.trip_delete))
                        }
                    }
                },
            )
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
        val tab = TripTab.entries[tabIndex]

        Column(Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = tabIndex) {
                TripTab.entries.forEachIndexed { index, item ->
                    Tab(
                        selected = index == tabIndex,
                        onClick = { tabIndex = index },
                        text = { Text(stringResource(item.title)) },
                    )
                }
            }
            // Заметки относятся ко всей поездке, поэтому календарь дней над ними не показывается.
            if (tab != TripTab.Notes) {
                DayStrip(state.days, state.day, onSelect = model::selectDay)
            }
            when (tab) {
                TripTab.Plan -> PlanTab(state, model, onAddPlace = { onAddPlace(state.day) }, onOpenPlace = onOpenPlace)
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
                }) { Text(stringResource(Res.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text(stringResource(Res.string.action_cancel)) }
            },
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
                        Text(stringResource(Res.string.day_number, index + 1))
                        Text(date.weekdayDayMonth(), style = MaterialTheme.typography.labelSmall)
                    }
                },
            )
        }
    }
}

@Composable
internal fun PlannedItemsSkeleton() {
    Column {
        repeat(3) {
            PlannedItemSkeleton()
            HorizontalDivider()
        }
    }
}
