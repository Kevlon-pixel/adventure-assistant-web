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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.data.TripRepository
import com.tripplanner.model.Category
import com.tripplanner.model.City
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Pace
import com.tripplanner.model.Plan
import com.tripplanner.model.PlanDay
import com.tripplanner.model.TravelProfile
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_done
import com.tripplanner.res.plan_change
import com.tripplanner.res.plan_city_option
import com.tripplanner.res.plan_day_summary
import com.tripplanner.res.plan_day_title
import com.tripplanner.res.plan_days
import com.tripplanner.res.plan_fewer_days
import com.tripplanner.res.plan_from
import com.tripplanner.res.plan_from_date
import com.tripplanner.res.plan_generate
import com.tripplanner.res.plan_interests
import com.tripplanner.res.plan_more_days
import com.tripplanner.res.plan_nothing
import com.tripplanner.res.plan_nothing_hint
import com.tripplanner.res.plan_options_empty
import com.tripplanner.res.plan_options_failed
import com.tripplanner.res.plan_options_slow
import com.tripplanner.res.plan_pace
import com.tripplanner.res.plan_save
import com.tripplanner.res.plan_slow
import com.tripplanner.res.plan_slow_hint
import com.tripplanner.res.plan_title
import com.tripplanner.res.plan_transport
import com.tripplanner.res.plan_trip_title
import com.tripplanner.res.plan_when
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.toUiText
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.stringResource

/** Города и категории, из которых собирается форма подбора. */
data class PlanOptions(val cities: List<City>, val categories: List<Category>) {
    /** Каталог пуст: подбирать маршрут не из чего. */
    val empty: Boolean get() = cities.isEmpty() || categories.isEmpty()
}

/**
 * @property plan подобранный сервером маршрут; null — пользователь ещё задаёт параметры
 * @property createdTripId поездка сохранена — экрану пора открыть её
 */
data class PlanState(
    val options: Load<PlanOptions> = Load(),
    val city: City? = null,
    val startDate: LocalDate,
    val days: Int = 2,
    val interests: Set<String> = emptySet(),
    val profile: TravelProfile = TravelProfile.Foot,
    val pace: Pace = Pace.Normal,
    val generating: Boolean = false,
    val plan: Plan? = null,
    val title: String = "",
    val createdTripId: String? = null,
    val message: UiText? = null,
) {
    val canGenerate: Boolean get() = city != null && !generating
    val canSave: Boolean get() = title.isNotBlank() && plan?.days.orEmpty().any { it.stops.isNotEmpty() }
}

/** Подбор предварительного маршрута: параметры → план от сервера → сохранение как поездки. */
class PlanViewModel(
    private val catalog: CatalogRepository,
    private val trips: TripRepository,
    session: SessionStore,
    startDate: LocalDate = today().plus(1, DateTimeUnit.DAY),
) : StateViewModel<PlanState>(
    PlanState(startDate = startDate, interests = session.user.value?.interests.orEmpty().toSet()),
) {
    init {
        loadOptions()
    }

    fun loadOptions() {
        update { it.copy(options = it.options.retry()) }
        launch(onError = { e -> update { it.copy(options = it.options.failed(e.toUiText())) } }) {
            val options = PlanOptions(catalog.cities(), catalog.categories())
            update { it.copy(options = it.options.ready(options), city = it.city ?: options.cities.firstOrNull()) }
        }
    }

    fun edit(change: PlanState.() -> PlanState) = update { it.change() }

    fun changeDays(delta: Int) = update { it.copy(days = (it.days + delta).coerceIn(1, MAX_DAYS)) }

    fun toggleInterest(slug: String) = update {
        it.copy(interests = if (slug in it.interests) it.interests - slug else it.interests + slug)
    }

    fun generate() {
        val form = current
        val from = form.city ?: return
        update { it.copy(generating = true) }
        launch(onError = { e -> update { it.copy(generating = false, message = e.toUiText()) } }) {
            val plan = catalog.plan(
                GeoPoint(from.lat, from.lon), form.days, form.interests.toList(), form.profile, form.pace,
            )
            update { it.copy(generating = false, plan = plan, title = from.name) }
        }
    }

    /** Возвращает к параметрам, чтобы подобрать маршрут заново. */
    fun reset() = update { it.copy(plan = null) }

    fun save() {
        val form = current
        val plan = form.plan ?: return
        launch(onError = { e -> update { it.copy(message = e.toUiText()) } }) {
            val end = form.startDate.plus(plan.days.size - 1, DateTimeUnit.DAY)
            val id = trips.createFromPlan(form.title, form.startDate, end, plan)
            update { it.copy(createdTripId = id) }
        }
    }

    fun messageShown() = update { it.copy(message = null) }

    private companion object {
        const val MAX_DAYS = 14
    }
}

@Composable
fun PlanScreen(
    onBack: () -> Unit,
    onCreated: (String) -> Unit,
    model: PlanViewModel = viewModel { with(AppGraph.instance) { PlanViewModel(catalog, trips, session) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    // Поездка сохранена: открыть её — дело экрана, модель о навигации не знает.
    LaunchedEffect(state.createdTripId) { state.createdTripId?.let(onCreated) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.plan_title)) },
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
            val plan = state.plan
            val options = state.options.value
            when {
                plan != null -> PlanResult(state, plan, model)
                // Сервер подбирает маршрут — по заготовке на каждый запрошенный день.
                // Запрос при этом продолжается: готовый маршрут сменит и скелетон, и это сообщение.
                state.generating -> SkeletonOrProblem(
                    problem = Problem(
                        stringResource(Res.string.plan_slow),
                        stringResource(Res.string.plan_slow_hint),
                    ),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        repeat(state.days) { PlanDaySkeleton() }
                    }
                }
                // Городов и категорий для формы нет: загружаются, не загрузились или каталог пуст.
                options == null || options.empty -> SkeletonOrProblem(
                    problem = if (options != null) {
                        Problem(stringResource(Res.string.plan_options_empty))
                    } else {
                        state.options.problem(
                            Res.string.plan_options_slow, Res.string.plan_options_failed, model::loadOptions,
                        )
                    },
                    resetKey = state.options.attempt,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        for (chips in listOf(1, 2, 8, 2, 3)) SectionSkeleton(chips)
                    }
                }
                else -> PlanForm(state, options, model)
            }
        }
    }
}

@Composable
private fun PlanForm(state: PlanState, options: PlanOptions, model: PlanViewModel) {
    var pickingDate by remember { mutableStateOf(false) }

    Section(stringResource(Res.string.plan_from)) {
        var expanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { expanded = true }) {
                Text(state.city?.name.orEmpty())
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                for (option in options.cities) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    Res.string.plan_city_option, option.name, placesCount(option.placesCount),
                                ),
                            )
                        },
                        onClick = {
                            model.edit { copy(city = option) }
                            expanded = false
                        },
                    )
                }
            }
        }
    }

    Section(stringResource(Res.string.plan_when)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { pickingDate = true }) {
                Icon(Icons.Default.DateRange, contentDescription = null)
                Text(
                    stringResource(Res.string.plan_from_date, state.startDate.dayMonth()),
                    Modifier.padding(start = 8.dp),
                )
            }
            val fewer = stringResource(Res.string.plan_fewer_days)
            OutlinedButton(
                onClick = { model.changeDays(-1) },
                enabled = state.days > 1,
            ) { Text("−", Modifier.semanticsLabel(fewer)) }
            Text(stringResource(Res.string.plan_days, state.days), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { model.changeDays(1) }) {
                Icon(Icons.Default.Add, contentDescription = stringResource(Res.string.plan_more_days))
            }
        }
    }

    Section(stringResource(Res.string.plan_interests)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (category in options.categories) {
                FilterChip(
                    selected = category.slug in state.interests,
                    onClick = { model.toggleInterest(category.slug) },
                    label = { Text(category.name) },
                )
            }
        }
    }

    Section(stringResource(Res.string.plan_transport)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in TravelProfile.entries) {
                FilterChip(
                    selected = option == state.profile,
                    onClick = { model.edit { copy(profile = option) } },
                    label = { Text(stringResource(option.title)) },
                )
            }
        }
    }

    Section(stringResource(Res.string.plan_pace)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in Pace.entries) {
                FilterChip(
                    selected = option == state.pace,
                    onClick = { model.edit { copy(pace = option) } },
                    label = { Text(stringResource(option.title)) },
                )
            }
        }
    }

    Button(onClick = model::generate, enabled = state.canGenerate, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.plan_generate))
    }

    if (pickingDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = state.startDate.toPickerMillis())
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { millis ->
                        model.edit { copy(startDate = pickerMillisToDate(millis)) }
                    }
                    pickingDate = false
                }) { Text(stringResource(Res.string.action_done)) }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }) { Text(stringResource(Res.string.action_cancel)) }
            },
        ) {
            DatePicker(picker)
        }
    }
}

@Composable
private fun PlanResult(state: PlanState, plan: Plan, model: PlanViewModel) {
    if (plan.days.all { it.stops.isEmpty() }) {
        // Сервер ответил, но подходящих мест рядом не нашлось: сохранять нечего.
        ProblemView(
            Problem(stringResource(Res.string.plan_nothing), stringResource(Res.string.plan_nothing_hint)),
        )
    } else {
        for (day in plan.days) {
            PlanDayCard(day, date = state.startDate.plus(day.dayIndex, DateTimeUnit.DAY))
        }
        OutlinedTextField(
            value = state.title,
            onValueChange = { model.edit { copy(title = it) } },
            label = { Text(stringResource(Res.string.plan_trip_title)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = model::save, enabled = state.canSave, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.plan_save))
        }
    }
    OutlinedButton(onClick = model::reset, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.plan_change))
    }
}

@Composable
private fun PlanDayCard(day: PlanDay, date: LocalDate) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.plan_day_title, day.dayIndex + 1, date.weekdayDayMonth()),
                style = MaterialTheme.typography.titleMedium,
            )
            if (day.stops.isNotEmpty()) {
                Hint(
                    stringResource(
                        Res.string.plan_day_summary, formatDistance(day.distanceM), formatDuration(day.durationMin),
                    ),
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
