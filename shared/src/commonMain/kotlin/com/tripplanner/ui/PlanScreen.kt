package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.userMessage
import com.tripplanner.model.Category
import com.tripplanner.model.City
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Pace
import com.tripplanner.model.Plan
import com.tripplanner.model.PlanDay
import com.tripplanner.model.TravelProfile
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** Подбор предварительного маршрута: параметры → план от сервера → сохранение как поездки. */
class PlanViewModel : ViewModel() {
    private val graph = AppGraph.instance

    var cities by mutableStateOf<List<City>>(emptyList())
        private set
    var categories by mutableStateOf<List<Category>>(emptyList())
        private set

    /** true, пока запрашиваются города и категории для формы. */
    var initializing by mutableStateOf(true)
        private set

    /** Текст ошибки, если города и категории получить не удалось. */
    var optionsError by mutableStateOf<String?>(null)
        private set

    /** Номер попытки загрузки формы: при повторе скелетон и его таймер начинаются заново. */
    var attempt by mutableStateOf(0)
        private set

    var city by mutableStateOf<City?>(null)
    var startDate by mutableStateOf(today().plus(1, DateTimeUnit.DAY))
    var days by mutableStateOf(2)
        private set
    var interests by mutableStateOf(graph.session.user.value?.interests.orEmpty().toSet())
        private set
    var profile by mutableStateOf(TravelProfile.Foot)
    var pace by mutableStateOf(Pace.Normal)

    var loading by mutableStateOf(false)
        private set
    var plan by mutableStateOf<Plan?>(null)
        private set
    var title by mutableStateOf("")
    var message by mutableStateOf<String?>(null)

    val canGenerate: Boolean get() = city != null && !loading
    val canSave: Boolean get() = title.isNotBlank() && plan?.days.orEmpty().any { it.stops.isNotEmpty() }

    init {
        loadOptions()
    }

    fun loadOptions() {
        attempt++
        initializing = true
        optionsError = null
        viewModelScope.launch {
            try {
                cities = graph.catalog.cities()
                categories = graph.catalog.categories()
                city = cities.firstOrNull()
            } catch (e: Exception) {
                optionsError = e.userMessage()
            } finally {
                initializing = false
            }
        }
    }

    fun changeDays(delta: Int) {
        days = (days + delta).coerceIn(1, MAX_DAYS)
    }

    fun toggleInterest(slug: String) {
        interests = if (slug in interests) interests - slug else interests + slug
    }

    fun generate() {
        val from = city ?: return
        loading = true
        viewModelScope.launch {
            try {
                plan = graph.catalog.plan(GeoPoint(from.lat, from.lon), days, interests.toList(), profile, pace)
                title = from.name
            } catch (e: Exception) {
                message = e.userMessage()
            } finally {
                loading = false
            }
        }
    }

    /** Возвращает к параметрам, чтобы подобрать маршрут заново. */
    fun reset() {
        plan = null
    }

    fun save(onCreated: (String) -> Unit) {
        val current = plan ?: return
        viewModelScope.launch {
            val end = startDate.plus(current.days.size - 1, DateTimeUnit.DAY)
            onCreated(graph.trips.createFromPlan(title, startDate, end, current))
        }
    }

    private companion object {
        const val MAX_DAYS = 14
    }
}

@Composable
fun PlanScreen(onBack: () -> Unit, onCreated: (String) -> Unit, model: PlanViewModel = viewModel { PlanViewModel() }) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(model.message, snackbar) { model.message = null }
    val plan = model.plan

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Подбор маршрута") },
                navigationIcon = { BackButton(onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                plan != null -> PlanResult(model, plan, onCreated)
                // Сервер подбирает маршрут — по заготовке на каждый запрошенный день.
                // Запрос при этом продолжается: готовый маршрут сменит и скелетон, и это сообщение.
                model.loading -> SkeletonOrProblem(
                    problem = Problem(
                        "Маршрут подбирается дольше обычного",
                        "Подождите ещё немного или проверьте соединение с интернетом",
                    ),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        repeat(model.days) { PlanDaySkeleton() }
                    }
                }
                // Городов и категорий для формы нет: загружаются, не загрузились или каталог пуст.
                model.cities.isEmpty() || model.categories.isEmpty() -> {
                    val error = model.optionsError
                    SkeletonOrProblem(
                        problem = when {
                            model.initializing ->
                                slowLoadingProblem("Параметры подбора загружаются слишком долго", model::loadOptions)
                            error != null ->
                                Problem("Не удалось загрузить параметры подбора", error, "Повторить" to model::loadOptions)
                            else -> Problem("В каталоге пока нет мест, из которых можно составить маршрут")
                        },
                        resetKey = model.attempt,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                            for (chips in listOf(1, 2, 8, 2, 3)) SectionSkeleton(chips)
                        }
                    }
                }
                else -> PlanForm(model)
            }
        }
    }
}

@Composable
private fun PlanForm(model: PlanViewModel) {
    var pickingDate by remember { mutableStateOf(false) }

    if (model.cities.isNotEmpty()) {
        Section("Откуда начинать") {
            var expanded by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { expanded = true }) {
                    Text(model.city?.name.orEmpty())
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    for (option in model.cities) {
                        DropdownMenuItem(
                            text = { Text("${option.name} · ${placesCount(option.placesCount)}") },
                            onClick = {
                                model.city = option
                                expanded = false
                            },
                        )
                    }
                }
            }
        }
    }

    Section("Когда") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { pickingDate = true }) {
                Icon(Icons.Default.DateRange, contentDescription = null)
                Text("с ${model.startDate.dayMonth()}", Modifier.padding(start = 8.dp))
            }
            OutlinedButton(onClick = { model.changeDays(-1) }, enabled = model.days > 1) { Text("−") }
            Text("${model.days} дн.", style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { model.changeDays(1) }) {
                Icon(Icons.Default.Add, contentDescription = "Больше дней")
            }
        }
    }

    if (model.categories.isNotEmpty()) {
        Section("Что интересно") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (category in model.categories) {
                    FilterChip(
                        selected = category.slug in model.interests,
                        onClick = { model.toggleInterest(category.slug) },
                        label = { Text(category.name) },
                    )
                }
            }
        }
    }

    Section("Как передвигаться") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in TravelProfile.entries) {
                FilterChip(
                    selected = option == model.profile,
                    onClick = { model.profile = option },
                    label = { Text(option.title) },
                )
            }
        }
    }

    Section("Темп") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in Pace.entries) {
                FilterChip(
                    selected = option == model.pace,
                    onClick = { model.pace = option },
                    label = { Text(option.title) },
                )
            }
        }
    }

    Button(onClick = model::generate, enabled = model.canGenerate, modifier = Modifier.fillMaxWidth()) {
        Text("Подобрать маршрут")
    }

    if (pickingDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = model.startDate.toPickerMillis())
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { model.startDate = pickerMillisToDate(it) }
                    pickingDate = false
                }) { Text("Готово") }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Отмена") } },
        ) {
            DatePicker(state)
        }
    }
}

@Composable
private fun PlanResult(model: PlanViewModel, plan: Plan, onCreated: (String) -> Unit) {
    if (plan.days.all { it.stops.isEmpty() }) {
        // Сервер ответил, но подходящих мест рядом не нашлось: сохранять нечего.
        ProblemView(
            Problem(
                "Подходящих мест не нашлось",
                "Попробуйте другой город, интересы, темп или способ передвижения",
            ),
        )
    } else {
        for (day in plan.days) {
            PlanDayCard(day, date = model.startDate.plus(day.dayIndex, DateTimeUnit.DAY))
        }
        OutlinedTextField(
            value = model.title,
            onValueChange = { model.title = it },
            label = { Text("Название поездки") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { model.save(onCreated) }, enabled = model.canSave, modifier = Modifier.fillMaxWidth()) {
            Text("Сохранить как поездку")
        }
    }
    OutlinedButton(onClick = model::reset, modifier = Modifier.fillMaxWidth()) {
        Text("Изменить параметры")
    }
}

@Composable
private fun PlanDayCard(day: PlanDay, date: LocalDate) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("День ${day.dayIndex + 1} · ${date.weekdayDayMonth()}", style = MaterialTheme.typography.titleMedium)
            if (day.stops.isNotEmpty()) {
                Text(
                    "${formatDistance(day.distanceM)} в пути · всего ${formatDuration(day.durationMin)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (stop in day.stops) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        formatTime(stop.startTime),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.width(48.dp),
                    )
                    Column {
                        Text(stop.place.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            formatDuration(stop.durationMin),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}
