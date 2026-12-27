package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Area
import com.tripplanner.model.AreaStatus
import com.tripplanner.model.TravelProfile
import com.tripplanner.res.Res
import com.tripplanner.res.action_retry
import com.tripplanner.res.area_failed
import com.tripplanner.res.area_places
import com.tripplanner.res.area_queue
import com.tripplanner.res.area_reason_limited
import com.tripplanner.res.area_reason_timeout
import com.tripplanner.res.area_reason_unavailable
import com.tripplanner.res.area_retrying
import com.tripplanner.res.area_stage_details
import com.tripplanner.res.area_stage_places
import com.tripplanner.res.area_stage_saving
import com.tripplanner.res.plan_approximate
import com.tripplanner.res.plan_building
import com.tripplanner.res.plan_day_empty
import com.tripplanner.res.plan_failed
import com.tripplanner.res.plan_loading
import com.tripplanner.res.plan_loading_hint
import com.tripplanner.res.plan_no_places
import com.tripplanner.res.plan_no_places_hint
import com.tripplanner.res.plan_nothing
import com.tripplanner.res.plan_nothing_hint
import com.tripplanner.res.plan_save_empty
import com.tripplanner.res.plan_source
import com.tripplanner.res.plan_title
import com.tripplanner.res.plan_try_car
import com.tripplanner.res.plan_uncovered
import com.tripplanner.res.plan_wait
import com.tripplanner.res.plan_waiting_hint
import com.tripplanner.res.travel_by_car
import com.tripplanner.res.travel_by_foot
import com.tripplanner.res.wizard_day_summary
import com.tripplanner.res.wizard_day_title
import com.tripplanner.res.wizard_day_total
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.NumberDisc
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteSpinner
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.bottomLine
import com.tripplanner.ui.kit.withHardSpaces
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Шаг «Готовый план»: пока места городов загружаются — ход загрузки, потом сам план. */
@Composable
internal fun PlanStep(state: TripWizardState, model: TripWizardViewModel, onOpenPlace: (String) -> Unit) {
    val found = state.plan?.days.orEmpty().any { it.stops.isNotEmpty() }
    // Место, у которого меняют время посещения, — ключом, чтобы окно пережило поворот. Хранится
    // над каркасом шага: при повороте он собирается иначе и своё состояние теряет.
    var durationFor by rememberSaveable { mutableStateOf<String?>(null) }
    for (day in state.plannedDays) {
        val stop = day.stops.find { stopKey(day.dayIndex, it.stop.place.id) == durationFor } ?: continue
        DurationDialog(
            minutes = stop.durationMin,
            askShift = false,
            onConfirm = { minutes, _ ->
                durationFor = null
                model.setDuration(day.dayIndex, stop.stop.place.id, minutes)
            },
            onDismiss = { durationFor = null },
        )
    }
    WizardPage(
        state,
        stringResource(Res.string.plan_title),
        model,
        bottom = {
            when {
                state.canGoOn -> WizardNextButton(state, model::next)
                else -> WithoutPlanButtons(state, model)
            }
        },
    ) { modifier ->
        when {
            found -> PlanDays(state, model, modifier, { durationFor = it }, onOpenPlace)
            state.plan != null -> WizardOptions(modifier) {
                NothingFound(state)
                state.cities.indices.filter(state::showsHighlights).forEach { Highlights(state, it, model, onOpenPlace) }
            }
            !state.areasReady -> WizardOptions(modifier) { PlacesLoading(state, model) }
            else -> WizardOptions(modifier) {
                val error = state.planError
                if (error != null) {
                    ProblemView(
                        Problem(
                            stringResource(Res.string.plan_failed),
                            error.resolve(),
                            stringResource(Res.string.action_retry) to model::retryPlan,
                        ),
                    )
                } else {
                    Hint(stringResource(Res.string.plan_building))
                    Skeleton { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { repeat(2) { PlanDaySkeleton() } } }
                }
            }
        }
    }
}

/** Плана ещё нет или не будет: можно подождать загрузки или сохранить поездку без мест. */
@Composable
private fun ColumnScope.WithoutPlanButtons(state: TripWizardState, model: TripWizardViewModel) {
    val loading = !state.areasReady && state.cities.any { state.areas[it.key]?.running != false }
    if (loading && !state.waiting) {
        RouteButton(stringResource(Res.string.plan_wait), model::waitForPlaces, Modifier.fillMaxWidth())
    }
    RouteButton(stringResource(Res.string.plan_save_empty), model::saveWithoutPlan, Modifier.fillMaxWidth(), ButtonKind.Second)
}

@Composable
private fun PlacesLoading(state: TripWizardState, model: TripWizardViewModel) {
    Column {
        RouteTitle(stringResource(Res.string.plan_loading), Modifier.semantics { heading() }, RouteText.t3)
        Hint(stringResource(if (state.waiting) Res.string.plan_waiting_hint else Res.string.plan_loading_hint))
    }
    val colors = state.cityPalette
    Column {
        state.cities.forEachIndexed { index, city ->
            val load = state.areas[city.key] ?: AreaLoad()
            Row(
                Modifier.fillMaxWidth().bottomLine().heightIn(min = 60.dp).padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.cities.size > 1) NumberDisc(index + 1, colors[index])
                Column(Modifier.weight(1f)) {
                    RouteTitle(city.name, style = RouteText.t3)
                    Text(
                        load.status().withHardSpaces(),
                        style = RouteText.t5,
                        color = LocalRouteColors.current.mut,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (!load.ready && !load.running) {
                        RouteTextButton(stringResource(Res.string.action_retry), { model.retryAreas(city) })
                    }
                }
                when {
                    load.ready -> RouteIcon(RouteIcons.Check, null)
                    load.running -> RouteSpinner()
                    else -> RouteIcon(RouteIcons.Warning, null, tint = LocalRouteColors.current.bad)
                }
            }
        }
    }
}

/** Что сейчас происходит с местами города. */
@Composable
private fun AreaLoad.status(): String {
    val area = area
    return when {
        error != null -> error.resolve()
        area == null -> stringResource(Res.string.area_queue)
        area.status == AreaStatus.Ready -> stringResource(Res.string.area_places, area.placesCount)
        area.status == AreaStatus.Failed ->
            listOfNotNull(stringResource(Res.string.area_failed), area.reason()).joinToString(" ")
        area.status == AreaStatus.Pending && area.error != null ->
            listOfNotNull(area.reason(), stringResource(Res.string.area_retrying)).joinToString(" ")
        area.stage == "places" -> stringResource(Res.string.area_stage_places)
        area.stage == "details" -> stringResource(Res.string.area_stage_details)
        area.stage == "saving" -> stringResource(Res.string.area_stage_saving)
        else -> stringResource(Res.string.area_queue)
    }
}

@Composable
private fun Area.reason(): String? = when (error) {
    "source_unavailable" -> stringResource(Res.string.area_reason_unavailable)
    "rate_limited" -> stringResource(Res.string.area_reason_limited)
    "timeout" -> stringResource(Res.string.area_reason_timeout)
    else -> null
}

/** Сервер ответил, но мест для плана нет: в городе их нет вовсе или не подошли к выбору. */
@Composable
private fun NothingFound(state: TripWizardState) {
    val empty = state.cities.all { state.areas[it.key]?.area?.placesCount == 0 }
    ProblemView(
        Problem(
            stringResource(if (empty) Res.string.plan_no_places else Res.string.plan_nothing),
            stringResource(
                when {
                    empty -> Res.string.plan_no_places_hint
                    state.plannedDays.any { state.carMayHelp(it.dayIndex) } -> Res.string.plan_try_car
                    else -> Res.string.plan_nothing_hint
                },
            ),
        ),
    )
}

@Composable
private fun PlanDays(
    state: TripWizardState,
    model: TripWizardViewModel,
    modifier: Modifier,
    onDuration: (stopKey: String) -> Unit,
    onOpenPlace: (String) -> Unit,
) {
    val first = state.start ?: return
    val days = state.plannedDays.groupBy { it.destinationIndex }
    val colors = state.cityPalette
    val inset = Modifier.padding(horizontal = ScreenPadding)
    LazyColumn(modifier, contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
        if (state.plan?.days.orEmpty().any { it.approximate && it.stops.isNotEmpty() }) {
            item(key = "approximate") { Box(inset.padding(bottom = 8.dp)) { Hint(stringResource(Res.string.plan_approximate)) } }
        }
        state.stays.forEachIndexed { index, stay ->
            item(key = "city-$index") {
                Column(inset.padding(top = if (index > 0) 24.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CityHeading(
                        stay.city.name,
                        formatDayRange(stay.start, stay.end),
                        number = if (state.cities.size > 1) index + 1 else null,
                        colors = colors[index],
                    )
                    Uncovered(state, index)
                }
            }
            items(days[index].orEmpty(), key = { "day-${it.dayIndex}" }) { day ->
                PlannedDaySection(
                    day = day,
                    title = stringResource(
                        Res.string.wizard_day_title, day.dayIndex + 1, first.plus(day.dayIndex, DateTimeUnit.DAY).weekdayDayMonth(),
                    ),
                    start = state.startName(stay.city),
                    startIcon = if (state.starts[stay.city.key]?.kind == TripWizardViewModel.POINT) RouteIcons.Pin else RouteIcons.Hotel,
                    colors = colors[index],
                    profile = state.profile,
                    carMayHelp = state.carMayHelp(day.dayIndex),
                    onDuration = { placeId -> onDuration(stopKey(day.dayIndex, placeId)) },
                    onRemove = { placeId -> model.removeStop(day.dayIndex, placeId) },
                )
            }
            if (state.showsHighlights(index)) {
                item(key = "highlights-$index") { Highlights(state, index, model, onOpenPlace) }
            }
        }
        item(key = "source") {
            Column(inset.padding(top = 16.dp)) {
                SourceNote(stringResource(Res.string.plan_source))
                state.cities.firstNotNullOfOrNull(state::addressSource)?.let { SourceNote(it) }
            }
        }
    }
}

/** Интересы, для которых в городе не нашлось мест: названы, чтобы пустота не выглядела ошибкой. */
@Composable
private fun Uncovered(state: TripWizardState, cityIndex: Int) {
    val missing = state.plan?.uncoveredInterests?.firstOrNull { it.destinationIndex == cityIndex }?.interests.orEmpty()
    val names = state.categories.value.orEmpty().filter { it.slug in missing }.joinToString(", ") { it.name }
    if (names.isNotEmpty()) Hint(stringResource(Res.string.plan_uncovered, names))
}

/** @param start откуда выходят утром и куда возвращаются; null — точка старта не выбрана или назвать её нечем */
@Composable
private fun PlannedDaySection(
    day: PlannedDay,
    title: String,
    start: String?,
    startIcon: ImageVector,
    colors: CityColors,
    profile: TravelProfile,
    carMayHelp: Boolean,
    onDuration: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 20.dp)) {
        Column(Modifier.padding(horizontal = ScreenPadding).padding(bottom = 8.dp)) {
            RouteTitle(title, Modifier.semantics { heading() }, RouteText.t3)
            if (day.stops.isEmpty()) {
                Hint(stringResource(Res.string.plan_day_empty))
                if (carMayHelp) Hint(stringResource(Res.string.plan_try_car))
                return@Column
            }
            if (day.distanceM != null && day.durationMin != null) {
                val total = formatDuration(day.durationMin)
                Hint(
                    if (day.distanceM > 0) {
                        stringResource(Res.string.wizard_day_summary, formatDistance(day.distanceM), stringResource(profile.byWhat), total)
                    } else {
                        // Одно место без точки старта: дороги в этом дне нет.
                        stringResource(Res.string.wizard_day_total, total)
                    },
                )
            }
            DayLoadNotice(day.load, day.knownMin, Modifier.padding(top = 8.dp), atLeast = day.durationMin == null)
        }
        if (day.stops.isNotEmpty()) DayTimeline(day, start, startIcon, colors, profile, onDuration, onRemove)
    }
}

/** Чем преодолевают дорогу: стоит рядом с расстоянием и временем. */
internal val TravelProfile.byWhat: StringResource
    get() = when (this) {
        TravelProfile.Foot -> Res.string.travel_by_foot
        TravelProfile.Car -> Res.string.travel_by_car
    }
