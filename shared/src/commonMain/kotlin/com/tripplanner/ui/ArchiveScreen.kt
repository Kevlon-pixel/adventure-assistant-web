package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.TripRepository
import com.tripplanner.model.TripSummary
import com.tripplanner.model.archived
import com.tripplanner.res.Res
import com.tripplanner.res.archive_empty
import com.tripplanner.res.archive_title
import com.tripplanner.res.archive_unfinished
import com.tripplanner.res.trips_read_failed
import com.tripplanner.res.trips_read_failed_hint
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteSnackbarHost
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.ScreenPadding
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

/**
 * @property today поездки, которые закончились раньше этого дня, лежат в архиве
 * @property all все поездки, вместе с действующими; null — список ещё читается из базы
 */
data class ArchiveState(val today: LocalDate, val all: List<TripSummary>? = null) {
    /** Поездки архива, последние сверху: в этом порядке их отдаёт база. */
    val trips: List<TripSummary>? get() = all?.archived(today)
}

class ArchiveViewModel(
    trips: TripRepository,
    today: LocalDate = today(),
) : StateViewModel<ArchiveState>(ArchiveState(today)) {
    init {
        viewModelScope.launch { trips.observeTrips().collect { list -> update { it.copy(all = list) } } }
    }

    /** Экран снова виден: пока его не было, часть поездок могла закончиться. */
    fun setToday(today: LocalDate) = update { it.copy(today = today) }
}

/**
 * Архив: поездки, которые закончились или которые убрали сюда вручную. Открываются, правятся и удаляются
 * они так же, как действующие.
 *
 * @param notices сообщение о поездке, экран которой только что закрылся
 */
@Composable
fun ArchiveScreen(
    notices: SnackbarHostState,
    onBack: () -> Unit,
    onOpenTrip: (String) -> Unit,
    model: ArchiveViewModel = viewModel { ArchiveViewModel(AppGraph.instance.trips) },
) {
    val state by model.state.collectAsStateWithLifecycle()
    TodayEffect(model, model::setToday)
    Scaffold(
        topBar = { RouteHeader(stringResource(Res.string.archive_title), onBack = onBack) },
        snackbarHost = { RouteSnackbarHost(notices) },
    ) { padding ->
        val list = state.trips
        when {
            list == null -> SkeletonOrProblem(
                problem = Problem(
                    stringResource(Res.string.trips_read_failed),
                    stringResource(Res.string.trips_read_failed_hint),
                ),
                modifier = Modifier.padding(padding).padding(horizontal = ScreenPadding, vertical = 4.dp),
            ) { TripCardsSkeleton() }
            list.isEmpty() -> ProblemView(
                Problem(stringResource(Res.string.archive_empty), icon = RouteIcons.Archive),
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = ScreenPadding, end = ScreenPadding, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(CARD_GAP),
            ) {
                items(list, key = { it.trip.id }) { summary ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TripCard(summary, onClick = { onOpenTrip(summary.trip.id) })
                        // Остаётся и после того, как даты прошли: поездку убрали раньше.
                        if (summary.trip.archived == true) UnfinishedMark()
                    }
                }
            }
        }
    }
}

@Composable
private fun UnfinishedMark() {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        RouteIcon(RouteIcons.Hourglass, null, size = 16.dp)
        Text(stringResource(Res.string.archive_unfinished), style = RouteText.t5Bold)
    }
}

/** Сообщает модели сегодняшнюю дату каждый раз, когда экран появляется: за полночь поездка уходит в архив. */
@Composable
internal fun TodayEffect(key: Any?, onToday: (LocalDate) -> Unit) = LifecycleStartEffect(key) {
    onToday(today())
    onStopOrDispose {}
}
