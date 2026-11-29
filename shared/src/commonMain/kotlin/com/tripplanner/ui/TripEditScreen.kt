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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

class TripEditViewModel(private val tripId: String?) : ViewModel() {
    private val graph = AppGraph.instance

    var title by mutableStateOf("")
    var description by mutableStateOf("")
    var startDate by mutableStateOf(today())
        private set
    var endDate by mutableStateOf(today().plus(2, DateTimeUnit.DAY))
        private set

    /** false, пока существующая поездка читается из базы. */
    var ready by mutableStateOf(tripId == null)
        private set

    val canSave: Boolean get() = ready && title.isNotBlank()

    init {
        if (tripId != null) {
            viewModelScope.launch {
                graph.trips.observeTrip(tripId).first()?.let { trip ->
                    title = trip.title
                    description = trip.description.orEmpty()
                    startDate = parseDate(trip.startDate)
                    endDate = parseDate(trip.endDate)
                }
                ready = true
            }
        }
    }

    fun setDates(start: LocalDate, end: LocalDate) {
        startDate = start
        endDate = end
    }

    fun save(onSaved: (String) -> Unit) {
        if (!canSave) return
        viewModelScope.launch {
            onSaved(graph.trips.saveTrip(tripId, title, description, startDate, endDate))
        }
    }
}

@Composable
fun TripEditScreen(
    tripId: String?,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
    model: TripEditViewModel = viewModel { TripEditViewModel(tripId) },
) {
    var pickingDates by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (tripId == null) "Новая поездка" else "Редактирование") },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        if (!model.ready) {
            SkeletonOrProblem(
                problem = Problem("Не удалось прочитать поездку", "Вернитесь назад и откройте её снова"),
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
                value = model.title,
                onValueChange = { model.title = it },
                label = { Text("Название") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = model.description,
                onValueChange = { model.description = it },
                label = { Text("Описание") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { pickingDates = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.DateRange, contentDescription = null)
                Text(
                    formatDateRange(model.startDate, model.endDate),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Button(
                onClick = { model.save(onSaved) },
                enabled = model.canSave,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Сохранить")
            }
        }
    }

    if (pickingDates) {
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = model.startDate.toPickerMillis(),
            initialSelectedEndDateMillis = model.endDate.toPickerMillis(),
        )
        DatePickerDialog(
            onDismissRequest = { pickingDates = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val start = state.selectedStartDateMillis
                        if (start != null) {
                            // Выбрана одна дата — поездка на один день.
                            val end = state.selectedEndDateMillis ?: start
                            model.setDates(pickerMillisToDate(start), pickerMillisToDate(end))
                        }
                        pickingDates = false
                    },
                    enabled = state.selectedStartDateMillis != null,
                ) { Text("Готово") }
            },
            dismissButton = { TextButton(onClick = { pickingDates = false }) { Text("Отмена") } },
        ) {
            DateRangePicker(
                state = state,
                title = { Text("Даты поездки", Modifier.padding(start = 24.dp, top = 16.dp)) },
                showModeToggle = false,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}
