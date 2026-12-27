package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.model.TripSummary
import com.tripplanner.model.active
import com.tripplanner.res.Res
import com.tripplanner.res.action_retry
import com.tripplanner.res.tab_trips
import com.tripplanner.res.trips_empty
import com.tripplanner.res.trips_empty_hint
import com.tripplanner.res.trips_load_failed
import com.tripplanner.res.trips_new
import com.tripplanner.res.trips_read_failed
import com.tripplanner.res.trips_read_failed_hint
import com.tripplanner.res.trips_sync_failed
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.kit.RouteBanner
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRefreshBox
import com.tripplanner.ui.kit.RouteSpinner
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.TripSign
import com.tripplanner.ui.kit.cityDays
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

/**
 * @property all все поездки вместе с архивными; null — список ещё читается из базы
 * @property today поездки, которые закончились раньше этого дня, лежат в архиве
 * @property attempt номер попытки обновления: при повторе скелетон и его таймер начинаются заново
 */
data class TripsState(
    val today: LocalDate,
    val all: List<TripSummary>? = null,
    val syncing: Boolean = false,
    val syncError: UiText? = null,
    val refreshing: Boolean = false,
    val attempt: Int = 0,
) {
    val trips: List<TripSummary>? get() = all?.active(today)
}

class TripsViewModel(
    trips: TripRepository,
    private val sync: SyncManager,
    today: LocalDate = today(),
) : StateViewModel<TripsState>(TripsState(today)) {
    init {
        viewModelScope.launch { trips.observeTrips().collect { list -> update { it.copy(all = list) } } }
        viewModelScope.launch {
            sync.state.collect { s -> update { it.copy(syncing = s.running, syncError = s.error?.toUiText()) } }
        }
    }

    /** Экран снова виден: пока его не было, мог наступить новый день, и часть поездок закончилась. */
    fun setToday(today: LocalDate) = update { it.copy(today = today) }

    fun refresh() {
        update { it.copy(refreshing = true, attempt = it.attempt + 1) }
        viewModelScope.launch {
            // О сбое расскажет состояние синхронизации — оно приходит отдельным потоком.
            sync.syncNow()
            update { it.copy(refreshing = false) }
        }
    }
}

@Composable
internal fun TripsTab(
    onOpenTrip: (String) -> Unit,
    onCreateTrip: () -> Unit,
    model: TripsViewModel = viewModel { with(AppGraph.instance) { TripsViewModel(trips, sync) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    TodayEffect(model, model::setToday)
    Scaffold(
        topBar = {
            RouteHeader(
                title = stringResource(Res.string.tab_trips),
                actions = {
                    if (state.syncing) RouteSpinner(Modifier.padding(end = 12.dp))
                    // Главное действие вкладки видно всегда: и над списком, и когда поездок ещё нет.
                    RouteButton(stringResource(Res.string.trips_new), onCreateTrip, icon = RouteIcons.Plus)
                },
            )
        },
        contentWindowInsets = TabInsets,
    ) { padding ->
        val list = state.trips
        if (list == null) {
            // Список ещё читается из базы устройства.
            SkeletonOrProblem(
                problem = Problem(
                    stringResource(Res.string.trips_read_failed),
                    stringResource(Res.string.trips_read_failed_hint),
                ),
                modifier = Modifier.padding(padding).padding(horizontal = ScreenPadding, vertical = 4.dp),
            ) { TripCardsSkeleton() }
            return@Scaffold
        }
        val syncError = state.syncError?.resolve()
        val showSyncError = syncError != null && list.isNotEmpty()
        val listState = rememberLazyListState()
        // Список держится за первую видимую карточку, и плашка, появившись над ней, осталась бы за верхним краем.
        // Кто уже прокрутил список, тому он не сдвигается. Эффект срабатывает до раскладки, без рывка.
        DisposableEffect(showSyncError) {
            val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
            if (showSyncError && atTop) listState.requestScrollToItem(0)
            onDispose {}
        }
        RouteRefreshBox(
            refreshing = state.refreshing,
            onRefresh = model::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = ScreenPadding, end = ScreenPadding, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(CARD_GAP),
            ) {
                // Над непустым списком ошибка синхронизации показывается плашкой;
                // при пустом о ней скажет экран проблемы ниже.
                if (syncError != null && showSyncError) {
                    item(key = "sync-error") {
                        RouteBanner(stringResource(Res.string.trips_sync_failed, syncError), RouteIcons.Offline)
                    }
                }
                items(list, key = { it.trip.id }) { summary ->
                    TripCard(summary, onClick = { onOpenTrip(summary.trip.id) })
                }
                if (list.isEmpty()) {
                    // Поездок нет: они могут ещё приехать с сервера, поэтому сначала скелетон.
                    item(key = "empty") {
                        SkeletonOrProblem(
                            problem = if (syncError != null) {
                                Problem(
                                    stringResource(Res.string.trips_load_failed),
                                    syncError,
                                    stringResource(Res.string.action_retry) to model::refresh,
                                    RouteIcons.Offline,
                                )
                            } else {
                                Problem(
                                    stringResource(Res.string.trips_empty),
                                    stringResource(Res.string.trips_empty_hint),
                                    icon = RouteIcons.Trips,
                                )
                            },
                            resetKey = state.attempt,
                        ) { TripCardsSkeleton() }
                    }
                }
            }
        }
    }
}

/** Просвет между карточками поездок в списке. */
internal val CARD_GAP = 16.dp

@Composable
internal fun TripCardsSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
        repeat(3) { TripCardSkeleton() }
    }
}

@Composable
internal fun TripCard(summary: TripSummary, onClick: () -> Unit) {
    val trip = summary.trip
    val days = remember(trip) { tripDays(trip.startDate, trip.endDate) }
    val cityByDay = remember(trip) { citiesByDay(trip.destinations.orEmpty(), days.size) }
    TripSign(
        title = trip.title,
        details = listOfNotNull(
            formatDateRange(trip.startDate, trip.endDate),
            placesCount(summary.itemsCount).takeIf { summary.itemsCount > 0 },
        ).joinToString(),
        cities = cityDays(days, cityByDay),
        onClick = onClick,
    )
}
