package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_delete
import com.tripplanner.res.plan_tab_add
import com.tripplanner.res.trip_actions
import com.tripplanner.res.trip_archive
import com.tripplanner.res.trip_delete
import com.tripplanner.res.trip_delete_or_archive
import com.tripplanner.res.trip_delete_title
import com.tripplanner.res.trip_delete_warning
import com.tripplanner.res.trip_delete_warning_guest
import com.tripplanner.res.trip_edit
import com.tripplanner.res.trip_edit_read_failed
import com.tripplanner.res.trip_edit_read_failed_hint
import com.tripplanner.res.trip_tab_calendar
import com.tripplanner.res.trip_tab_map
import com.tripplanner.res.trip_tab_notes
import com.tripplanner.res.trip_tab_plan
import com.tripplanner.res.trip_unarchive
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.DayRibbon
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteSheet
import com.tripplanner.ui.kit.RouteSnackbarHost
import com.tripplanner.ui.kit.RouteTabs
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.cityDays
import com.tripplanner.ui.kit.withHardSpaces
import io.github.vinceglb.filekit.delete
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class TripTab(val title: StringResource) {
    Plan(Res.string.trip_tab_plan),
    Calendar(Res.string.trip_tab_calendar),
    Map(Res.string.trip_tab_map),
    Notes(Res.string.trip_tab_notes),
}

/**
 * Экран поездки. Шапка цвета города выбранного дня: название, даты и вкладки; редкие действия (изменить,
 * убрать в архив, удалить) убраны в меню. Ниже лента дней; у плана и календаря главное действие закреплено внизу.
 *
 * @param signedIn false — гость: других устройств с этой поездкой нет
 * @param onArchived поездку убрали в архив: экран нужно закрыть и сказать об этом
 */
@Composable
fun TripScreen(
    tripId: String,
    signedIn: Boolean,
    onBack: () -> Unit,
    onArchived: () -> Unit,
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
    LaunchedEffect(state.archived) { if (state.archived) onArchived() }
    TodayEffect(model, model::setToday)

    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    val trip = state.trip
    val tab = TripTab.entries[tabIndex]
    val cities = cityDays(state.days, state.dayCities)
    val city = cities.lastOrNull { it.firstDay <= state.day }

    Scaffold(
        snackbarHost = { RouteSnackbarHost(snackbar) },
        topBar = {
            RouteHeader(
                title = trip?.title.orEmpty(),
                onBack = onBack,
                subtitle = trip?.let { formatDateRange(it.startDate, it.endDate) },
                sign = city?.colors,
                actions = {
                    if (trip != null) {
                        RouteIconButton(RouteIcons.More, stringResource(Res.string.trip_actions), { menuOpen = true })
                    }
                },
            ) {
                if (trip != null) {
                    RouteTabs(TripTab.entries.map { stringResource(it.title) }, tabIndex, onSelect = { tabIndex = it })
                }
            }
        },
        bottomBar = {
            // Добавить место — главное действие плана и календаря; на карте и в заметках его нет.
            if (trip != null) {
                when (tab) {
                    TripTab.Plan -> PlanBar(state, onAdd = { onAddPlace(state.day) })
                    TripTab.Calendar -> PinnedActionBar(stringResource(Res.string.plan_tab_add)) { onAddPlace(state.day) }
                    TripTab.Map, TripTab.Notes -> Unit
                }
            }
        },
    ) { padding ->
        if (trip == null || city == null) {
            SkeletonOrProblem(
                problem = Problem(
                    stringResource(Res.string.trip_edit_read_failed),
                    stringResource(Res.string.trip_edit_read_failed_hint),
                ),
                modifier = Modifier.padding(padding),
            ) { PlannedItemsSkeleton() }
            return@Scaffold
        }

        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            // Заметки относятся ко всей поездке, а у календаря дни выбираются в сетке месяца.
            if (tab == TripTab.Plan || tab == TripTab.Map) {
                DayRibbon(cities, state.day, onSelect = model::selectDay)
            }
            when (tab) {
                TripTab.Plan -> PlanTab(state, cities, model, onOpenPlace = onOpenPlace)
                TripTab.Calendar -> CalendarTab(
                    state = state,
                    cities = cities,
                    onSelectDay = model::selectDay,
                    onOpenPlace = onOpenPlace,
                    onOpenPlan = { tabIndex = TripTab.Plan.ordinal },
                )
                TripTab.Map -> MapTab(state, city.colors, model, onOpenPlace)
                TripTab.Notes -> NotesTab(state, model)
            }
        }
    }

    if (menuOpen && trip != null) {
        RouteSheet(trip.title, onDismiss = { menuOpen = false }) {
            RouteRow(stringResource(Res.string.trip_edit), icon = RouteIcons.Edit, onClick = {
                menuOpen = false
                onEdit()
            })
            if (state.canArchive) {
                RouteRow(stringResource(Res.string.trip_archive), icon = RouteIcons.Archive, onClick = {
                    menuOpen = false
                    model.archive()
                })
            }
            if (state.canUnarchive) {
                RouteRow(stringResource(Res.string.trip_unarchive), icon = RouteIcons.Archive, onClick = {
                    menuOpen = false
                    model.unarchive()
                })
            }
            RouteRow(
                stringResource(Res.string.trip_delete),
                icon = RouteIcons.Delete,
                danger = true,
                divider = false,
                onClick = {
                    menuOpen = false
                    confirmingDelete = true
                },
            )
        }
    }
    if (confirmingDelete) {
        RouteDialog(
            title = stringResource(Res.string.trip_delete_title),
            text = stringResource(if (signedIn) Res.string.trip_delete_warning else Res.string.trip_delete_warning_guest),
            onDismiss = { confirmingDelete = false },
            confirm = DialogAction(stringResource(Res.string.action_delete), danger = true) {
                confirmingDelete = false
                model.delete()
            },
            dismiss = DialogAction(stringResource(Res.string.action_cancel)) { confirmingDelete = false },
            content = if (!state.canArchive) {
                null
            } else {
                {
                    Text(stringResource(Res.string.trip_delete_or_archive).withHardSpaces())
                    RouteButton(
                        text = stringResource(Res.string.trip_archive),
                        onClick = {
                            confirmingDelete = false
                            model.archive()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        kind = ButtonKind.Second,
                        icon = RouteIcons.Archive,
                    )
                }
            },
        )
    }
}

@Composable
internal fun PlannedItemsSkeleton() {
    Column(Modifier.padding(horizontal = ScreenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(3) { PlannedItemSkeleton() }
    }
}
