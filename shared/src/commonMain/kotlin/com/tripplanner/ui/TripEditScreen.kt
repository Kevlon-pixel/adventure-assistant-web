package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.tripplanner.res.trip_edit_dates
import com.tripplanner.res.trip_edit_description
import com.tripplanner.res.trip_edit_existing
import com.tripplanner.res.trip_edit_read_failed
import com.tripplanner.res.trip_edit_read_failed_hint
import com.tripplanner.res.trip_edit_title
import com.tripplanner.res.trip_edit_too_long
import com.tripplanner.ui.base.StateViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import org.jetbrains.compose.resources.stringResource

/**
 * @property ready false, пока поездка читается из базы
 * @property savedTripId поездка сохранена — экрану пора закрыться
 */
data class TripEditState(
    val title: String = "",
    val description: String = "",
    val startDate: LocalDate,
    val endDate: LocalDate,
    val ready: Boolean,
    val savedTripId: String? = null,
) {
    /** Поездка длиннее, чем принимает сервер. */
    val tooLong: Boolean get() = !fitsTrip(startDate, endDate)
    val canSave: Boolean
        get() = ready && !tooLong && title.isNotBlank() && title.symbolCount() <= MAX_TRIP_TITLE_LENGTH
}

private fun fitsTrip(start: LocalDate, end: LocalDate): Boolean = start.daysUntil(end) < MAX_TRIP_DAYS

/** Правка названия, описания и дат поездки. */
class TripEditViewModel(
    private val tripId: String,
    private val trips: TripRepository,
) : StateViewModel<TripEditState>(TripEditState(startDate = today(), endDate = today(), ready = false)) {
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
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.trip_edit_existing)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = state.title,
                onValueChange = model::setTitle,
                label = { Text(stringResource(Res.string.trip_edit_title)) },
                supportingText = limitHint(state.title, MAX_TRIP_TITLE_LENGTH),
                isError = state.title.symbolCount() > MAX_TRIP_TITLE_LENGTH,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.description,
                onValueChange = { model.edit { copy(description = it) } },
                label = { Text(stringResource(Res.string.trip_edit_description)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { pickingDates = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.DateRange, contentDescription = null)
                Text(formatDateRange(state.startDate, state.endDate), modifier = Modifier.padding(start = 8.dp))
            }
            if (state.tooLong) {
                Text(
                    stringResource(Res.string.trip_edit_too_long, MAX_TRIP_DAYS),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(onClick = model::save, enabled = state.canSave, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.action_save))
            }
        }
    }

    if (pickingDates) {
        val picker = rememberDateRangePickerState(
            initialSelectedStartDateMillis = state.startDate.toPickerMillis(),
            initialSelectedEndDateMillis = state.endDate.toPickerMillis(),
        )
        val start = picker.selectedStartDateMillis?.let(::pickerMillisToDate)
        // Выбрана одна дата — поездка на один день.
        val end = picker.selectedEndDateMillis?.let(::pickerMillisToDate) ?: start
        val fits = start == null || end == null || fitsTrip(start, end)
        DatePickerDialog(
            onDismissRequest = { pickingDates = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (start != null && end != null) model.edit { copy(startDate = start, endDate = end) }
                        pickingDates = false
                    },
                    enabled = start != null && fits,
                ) { Text(stringResource(Res.string.action_done)) }
            },
            dismissButton = {
                TextButton(onClick = { pickingDates = false }) { Text(stringResource(Res.string.action_cancel)) }
            },
        ) {
            DateRangePicker(
                state = picker,
                title = {
                    Text(
                        if (fits) {
                            stringResource(Res.string.trip_edit_dates)
                        } else {
                            stringResource(Res.string.trip_edit_too_long, MAX_TRIP_DAYS)
                        },
                        color = if (fits) Color.Unspecified else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 24.dp, top = 16.dp),
                    )
                },
                showModeToggle = false,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}
