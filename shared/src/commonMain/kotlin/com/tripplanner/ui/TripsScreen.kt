package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.model.TripSummary
import com.tripplanner.res.Res
import com.tripplanner.res.action_retry
import com.tripplanner.res.tab_trips
import com.tripplanner.res.trips_empty
import com.tripplanner.res.trips_empty_hint
import com.tripplanner.res.trips_load_failed
import com.tripplanner.res.trips_new
import com.tripplanner.res.trips_new_hint
import com.tripplanner.res.trips_plan
import com.tripplanner.res.trips_plan_hint
import com.tripplanner.res.trips_read_failed
import com.tripplanner.res.trips_read_failed_hint
import com.tripplanner.res.trips_sync_failed
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.base.toUiText
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * @property trips null — список ещё читается из базы
 * @property attempt номер попытки обновления: при повторе скелетон и его таймер начинаются заново
 */
data class TripsState(
    val trips: List<TripSummary>? = null,
    val syncing: Boolean = false,
    val syncError: UiText? = null,
    val refreshing: Boolean = false,
    val attempt: Int = 0,
)

class TripsViewModel(trips: TripRepository, private val sync: SyncManager) : StateViewModel<TripsState>(TripsState()) {
    init {
        viewModelScope.launch { trips.observeTrips().collect { list -> update { it.copy(trips = list) } } }
        viewModelScope.launch {
            sync.state.collect { s -> update { it.copy(syncing = s.running, syncError = s.error?.toUiText()) } }
        }
    }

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
    onPlan: () -> Unit,
    model: TripsViewModel = viewModel { with(AppGraph.instance) { TripsViewModel(trips, sync) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.tab_trips)) },
                actions = {
                    if (state.syncing) {
                        CircularProgressIndicator(Modifier.padding(end = 16.dp).size(20.dp), strokeWidth = 2.dp)
                    }
                },
            )
        },
        contentWindowInsets = TabInsets,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
        // Два способа начать поездку стоят рядом и на виду: собрать самому или получить готовый план.
        Row(
            // Плитки одной высоты, даже когда подпись одной из них занимает две строки.
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ActionTile(
                icon = Icons.Default.Add,
                title = stringResource(Res.string.trips_new),
                hint = stringResource(Res.string.trips_new_hint),
                container = MaterialTheme.colorScheme.tertiary,
                content = MaterialTheme.colorScheme.onTertiary,
                onClick = onCreateTrip,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            ActionTile(
                icon = Icons.Default.Star,
                title = stringResource(Res.string.trips_plan),
                hint = stringResource(Res.string.trips_plan_hint),
                container = MaterialTheme.colorScheme.primary,
                content = MaterialTheme.colorScheme.onPrimary,
                onClick = onPlan,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        val list = state.trips
        if (list == null) {
            // Список ещё читается из базы устройства.
            SkeletonOrProblem(
                problem = Problem(
                    stringResource(Res.string.trips_read_failed),
                    stringResource(Res.string.trips_read_failed_hint),
                ),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) { TripCardsSkeleton() }
            return@Column
        }
        val syncError = state.syncError?.resolve()
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = model::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Над непустым списком ошибка синхронизации показывается строкой;
                // при пустом о ней скажет экран проблемы ниже.
                if (syncError != null && list.isNotEmpty()) {
                    item(key = "sync-error") {
                        Text(
                            stringResource(Res.string.trips_sync_failed, syncError),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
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
                                )
                            } else {
                                Problem(
                                    stringResource(Res.string.trips_empty),
                                    stringResource(Res.string.trips_empty_hint),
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
}

@Composable
private fun TripCardsSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(3) { TripCardSkeleton() }
    }
}

/** Крупная кнопка действия: значок, название и одна поясняющая строка. */
@Composable
private fun ActionTile(
    icon: ImageVector,
    title: String,
    hint: String,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(onClick = onClick, shape = CardShape, color = container, contentColor = content, modifier = modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.85f), maxLines = 1)
        }
    }
}

@Composable
private fun TripCard(summary: TripSummary, onClick: () -> Unit) {
    val trip = summary.trip
    ContentCard(Modifier.fillMaxWidth().clip(CardShape).clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(trip.title, style = MaterialTheme.typography.titleMedium)
            Text(formatDateRange(trip.startDate, trip.endDate), style = MaterialTheme.typography.bodyMedium)
            if (summary.itemsCount > 0) {
                Text(
                    placesCount(summary.itemsCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
