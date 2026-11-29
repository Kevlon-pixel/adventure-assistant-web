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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.TripRepository
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_done
import com.tripplanner.res.action_save
import com.tripplanner.res.trip_edit_dates
import com.tripplanner.res.trip_edit_description
import com.tripplanner.res.trip_edit_existing
import com.tripplanner.res.trip_edit_new
import com.tripplanner.res.trip_edit_read_failed
import com.tripplanner.res.trip_edit_read_failed_hint
import com.tripplanner.res.trip_edit_title
import com.tripplanner.ui.base.StateViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.stringResource

/**
 * @property ready false, пока существующая поездка читается из базы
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
    val canSave: Boolean get() = ready && title.isNotBlank()
}

/** tripId == null — новая поездка. */
class TripEditViewModel(
    private val tripId: String?,
    private val trips: TripRepository,
    start: LocalDate = today(),
) : StateViewModel<TripEditState>(
    TripEditState(startDate = start, endDate = start.plus(DEFAULT_LENGTH_DAYS - 1, DateTimeUnit.DAY), ready = tripId == null),
) {
    init {
        if (tripId != null) {
            viewModelScope.launch {
                val trip = trips.observeTrip(tripId).first()
                update {
                    if (trip == null) {
                        it.copy(ready = true)
                    } else {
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
        }
    }

    fun edit(change: TripEditState.() -> TripEditState) = update { it.change() }

    fun save() {
        val form = current
        if (!form.canSave) return
        viewModelScope.launch {
            val id = trips.saveTrip(tripId, form.title, form.description, form.startDate, form.endDate)
            update { it.copy(savedTripId = id) }
        }
    }

    private companion object {
        /** Новая поездка по умолчанию — на три дня, начиная с сегодняшнего. */
        const val DEFAULT_LENGTH_DAYS = 3
    }
}

@Composable
fun TripEditScreen(
    tripId: String?,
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
                title = {
                    Text(stringResource(if (tripId == null) Res.string.trip_edit_new else Res.string.trip_edit_existing))
                },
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
                onValueChange = { model.edit { copy(title = it) } },
                label = { Text(stringResource(Res.string.trip_edit_title)) },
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
        DatePickerDialog(
            onDismissRequest = { pickingDates = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val start = picker.selectedStartDateMillis
                        if (start != null) {
                            // Выбрана одна дата — поездка на один день.
                            val end = picker.selectedEndDateMillis ?: start
                            model.edit { copy(startDate = pickerMillisToDate(start), endDate = pickerMillisToDate(end)) }
                        }
                        pickingDates = false
                    },
                    enabled = picker.selectedStartDateMillis != null,
                ) { Text(stringResource(Res.string.action_done)) }
            },
            dismissButton = {
                TextButton(onClick = { pickingDates = false }) { Text(stringResource(Res.string.action_cancel)) }
            },
        ) {
            DateRangePicker(
                state = picker,
                title = { Text(stringResource(Res.string.trip_edit_dates), Modifier.padding(start = 24.dp, top = 16.dp)) },
                showModeToggle = false,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}
