package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.MAX_TRIP_DAYS
import com.tripplanner.data.MAX_TRIP_TITLE_LENGTH
import com.tripplanner.data.TripRepository
import com.tripplanner.data.limitInput
import com.tripplanner.data.symbolCount
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_done
import com.tripplanner.res.action_save
import com.tripplanner.res.input_limit
import com.tripplanner.res.trip_edit_dates
import com.tripplanner.res.trip_edit_description
import com.tripplanner.res.trip_edit_existing
import com.tripplanner.res.trip_edit_read_failed
import com.tripplanner.res.trip_edit_read_failed_hint
import com.tripplanner.res.trip_edit_title
import com.tripplanner.res.trip_edit_too_long
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.kit.ActionPair
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.FieldError
import com.tripplanner.ui.kit.RangeCalendar
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteField
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteSheet
import com.tripplanner.ui.kit.ScreenPadding
import kotlin.math.max
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import org.jetbrains.compose.resources.stringResource

/**
 * @property ready false, пока поездка читается из базы
 * @property today раньше этого дня поездку не назначить
 * @property original даты, с которыми поездка сохранена; null — она ещё читается
 * @property savedTripId поездка сохранена — экрану пора закрыться
 */
data class TripEditState(
    val title: String = "",
    val description: String = "",
    val startDate: LocalDate,
    val endDate: LocalDate,
    val today: LocalDate,
    val original: TripDates? = null,
    val ready: Boolean,
    val savedTripId: String? = null,
) {
    /** Поездка длиннее, чем принимает сервер. */
    val tooLong: Boolean get() = !fitsTrip(startDate, endDate)
    val canSave: Boolean
        get() = ready && !tooLong && allows(startDate, endDate) && title.isNotBlank() && title.symbolCount() <= MAX_TRIP_TITLE_LENGTH

    /** Прошедшие дни выбрать нельзя; у начавшейся поездки остаётся её собственное начало. */
    fun canPick(date: LocalDate): Boolean = date >= today || date == original?.start

    /** Прежние даты годятся всегда: у прошедшей поездки можно поправить название и описание. */
    fun allows(start: LocalDate, end: LocalDate): Boolean =
        TripDates(start, end) == original || (canPick(start) && end >= today)
}

data class TripDates(val start: LocalDate, val end: LocalDate)

private fun fitsTrip(start: LocalDate, end: LocalDate): Boolean = start.daysUntil(end) < MAX_TRIP_DAYS

/** Правка названия, описания и дат поездки. */
class TripEditViewModel(
    private val tripId: String,
    private val trips: TripRepository,
    today: LocalDate = today(),
) : StateViewModel<TripEditState>(TripEditState(startDate = today, endDate = today, today = today, ready = false)) {
    init {
        viewModelScope.launch {
            // Поездки может уже не быть: её удалили на другом устройстве.
            val trip = trips.observeTrip(tripId).first() ?: return@launch
            update {
                it.copy(
                    title = trip.title,
                    description = trip.description.orEmpty(),
                    startDate = trip.startDate,
                    endDate = trip.endDate,
                    original = TripDates(trip.startDate, trip.endDate),
                    ready = true,
                )
            }
        }
    }

    fun edit(change: TripEditState.() -> TripEditState) = update { it.change() }

    fun setTitle(value: String) = update { it.copy(title = limitInput(it.title, value, MAX_TRIP_TITLE_LENGTH)) }

    fun save() {
        val form = current
        if (!form.canSave) return
        viewModelScope.launch {
            val id = trips.saveTrip(tripId, form.title, form.description, form.startDate, form.endDate)
            update { it.copy(savedTripId = id) }
        }
    }
}

@Composable
fun TripEditScreen(
    tripId: String,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
    model: TripEditViewModel = viewModel { TripEditViewModel(tripId, AppGraph.instance.trips) },
) {
    val state by model.state.collectAsStateWithLifecycle()
    var pickingDates by remember { mutableStateOf(false) }
    LaunchedEffect(state.savedTripId) { state.savedTripId?.let(onSaved) }

    Scaffold(
        topBar = { RouteHeader(stringResource(Res.string.trip_edit_existing), onBack = onBack) },
    ) { padding ->
        if (!state.ready) {
            SkeletonOrProblem(
                problem = Problem(
                    stringResource(Res.string.trip_edit_read_failed),
                    stringResource(Res.string.trip_edit_read_failed_hint),
                ),
                modifier = Modifier.padding(padding),
            ) { FormSkeleton() }
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val titleHint = inputLimit(state.title, MAX_TRIP_TITLE_LENGTH)
            RouteField(
                value = state.title,
                onValueChange = model::setTitle,
                label = stringResource(Res.string.trip_edit_title),
                error = titleHint.takeIf { state.title.symbolCount() > MAX_TRIP_TITLE_LENGTH },
                hint = titleHint,
            )
            RouteField(
                value = state.description,
                onValueChange = { model.edit { copy(description = it) } },
                label = stringResource(Res.string.trip_edit_description),
                singleLine = false,
                minLines = 2,
            )
            Column {
                RouteButton(
                    text = formatDateRange(state.startDate, state.endDate),
                    onClick = { pickingDates = true },
                    modifier = Modifier.fillMaxWidth(),
                    kind = ButtonKind.Second,
                    icon = RouteIcons.Calendar,
                )
                if (state.tooLong) FieldError(stringResource(Res.string.trip_edit_too_long, MAX_TRIP_DAYS))
            }
            RouteButton(
                text = stringResource(Res.string.action_save),
                onClick = model::save,
                modifier = Modifier.fillMaxWidth(),
                enabled = state.canSave,
            )
        }
    }

    if (pickingDates) {
        DatesSheet(state, onDismiss = { pickingDates = false }) { start, end ->
            model.edit { copy(startDate = start, endDate = end) }
            pickingDates = false
        }
    }
}

/** Выбор дат поездки. Выбрана одна дата — поездка на один день. */
@Composable
private fun DatesSheet(state: TripEditState, onDismiss: () -> Unit, onConfirm: (LocalDate, LocalDate) -> Unit) {
    var start by remember { mutableStateOf(state.startDate) }
    var end by remember { mutableStateOf<LocalDate?>(state.endDate) }
    val until = end ?: start
    val fits = fitsTrip(start, until)
    RouteSheet(
        title = stringResource(Res.string.trip_edit_dates),
        onDismiss = onDismiss,
        scroll = false,
        footer = {
            ActionPair {
                RouteButton(stringResource(Res.string.action_cancel), onDismiss, kind = ButtonKind.Second)
                RouteButton(
                    text = stringResource(Res.string.action_done),
                    onClick = { onConfirm(start, until) },
                    enabled = fits && state.allows(start, until),
                )
            }
        },
    ) {
        if (!fits) {
            FieldError(
                stringResource(Res.string.trip_edit_too_long, MAX_TRIP_DAYS),
                Modifier.padding(horizontal = ScreenPadding),
            )
        }
        RangeCalendar(
            start = start,
            end = end,
            onChange = { from, to ->
                start = from
                end = to
            },
            canPick = state::canPick,
            firstMonth = minOf(state.today, state.startDate),
            lastMonth = LAST_MONTH,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/** Дальше этого месяца календарь не листается. */
private val LAST_MONTH = LocalDate(2100, 12, 1)

/** Подсказка о пределе под полем, когда текст дошёл до него; null — места ещё достаточно. */
@Composable
internal fun inputLimit(text: String, max: Int): String? =
    if (text.symbolCount() < max) null else stringResource(Res.string.input_limit, max)
