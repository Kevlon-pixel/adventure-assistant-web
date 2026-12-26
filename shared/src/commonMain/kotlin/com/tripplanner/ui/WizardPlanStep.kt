package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Area
import com.tripplanner.model.AreaStatus
import com.tripplanner.model.RouteLeg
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
import com.tripplanner.res.plan_back
import com.tripplanner.res.plan_building
import com.tripplanner.res.plan_day_empty
import com.tripplanner.res.plan_day_summary
import com.tripplanner.res.plan_day_title
import com.tripplanner.res.plan_failed
import com.tripplanner.res.plan_leg
import com.tripplanner.res.plan_loading
import com.tripplanner.res.plan_loading_hint
import com.tripplanner.res.plan_no_places
import com.tripplanner.res.plan_no_places_hint
import com.tripplanner.res.plan_nothing
import com.tripplanner.res.plan_nothing_hint
import com.tripplanner.res.plan_remove
import com.tripplanner.res.plan_save_empty
import com.tripplanner.res.plan_source
import com.tripplanner.res.plan_start_center
import com.tripplanner.res.plan_start_center_address
import com.tripplanner.res.plan_start_from
import com.tripplanner.res.plan_title
import com.tripplanner.res.plan_try_car
import com.tripplanner.res.plan_uncovered
import com.tripplanner.res.plan_wait
import com.tripplanner.res.plan_waiting_hint
import com.tripplanner.ui.base.resolve
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.stringResource

/** Шаг «Готовый план»: пока места городов загружаются — ход загрузки, потом сам план. */
@Composable
internal fun PlanStep(state: TripWizardState, model: TripWizardViewModel, onOpenPlace: (String) -> Unit) {
    val found = state.plan?.days.orEmpty().any { it.stops.isNotEmpty() }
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
            found -> PlanDays(state, model, modifier, onOpenPlace)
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
        Button(onClick = model::waitForPlaces, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(Res.string.plan_wait), style = MaterialTheme.typography.titleMedium)
        }
    }
    OutlinedButton(
        onClick = model::saveWithoutPlan,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp),
    ) { Text(stringResource(Res.string.plan_save_empty), style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun PlacesLoading(state: TripWizardState, model: TripWizardViewModel) {
    Text(stringResource(Res.string.plan_loading), style = MaterialTheme.typography.titleLarge)
    Hint(stringResource(if (state.waiting) Res.string.plan_waiting_hint else Res.string.plan_loading_hint))
    ContentCard(Modifier.fillMaxWidth()) {
        state.cities.forEachIndexed { index, city ->
            if (index > 0) RowDivider()
            val load = state.areas[city.key] ?: AreaLoad()
            Row(
                Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(city.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        load.status(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (!load.ready && !load.running) WizardRetryButton { model.retryAreas(city) }
                }
                when {
                    load.ready -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    load.running -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    else -> Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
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
private fun PlanDays(state: TripWizardState, model: TripWizardViewModel, modifier: Modifier, onOpenPlace: (String) -> Unit) {
    val first = state.start ?: return
    val days = state.plannedDays.groupBy { it.destinationIndex }
    LazyColumn(modifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.plan?.days.orEmpty().any { it.approximate && it.stops.isNotEmpty() }) {
            item(key = "approximate") { Hint(stringResource(Res.string.plan_approximate)) }
        }
        state.stays.forEachIndexed { index, stay ->
            item(key = "city-$index") {
                Column(
                    Modifier.padding(top = if (index > 0) 12.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (state.cities.size > 1) CityNumber(index + 1)
                        Column {
                            Text(stay.city.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                            Hint(formatDayRange(stay.start, stay.end))
                        }
                    }
                    Uncovered(state, index)
                }
            }
            items(days[index].orEmpty(), key = { "day-${it.dayIndex}" }) { day ->
                PlannedDayCard(
                    day = day,
                    title = stringResource(
                        Res.string.plan_day_title, day.dayIndex + 1, first.plus(day.dayIndex, DateTimeUnit.DAY).weekdayDayMonth(),
                    ),
                    start = startLabel(state, index),
                    carMayHelp = state.carMayHelp(day.dayIndex),
                    onRemove = { placeId -> model.removeStop(day.dayIndex, placeId) },
                )
            }
            if (state.showsHighlights(index)) {
                item(key = "highlights-$index") { Highlights(state, index, model, onOpenPlace) }
            }
        }
        item(key = "source") {
            Column {
                SourceNote(stringResource(Res.string.plan_source))
                state.cities.firstNotNullOfOrNull(state::addressSource)?.let { SourceNote(it) }
            }
        }
    }
}

/** Откуда выходят утром: отель, подпись или адрес точки, без них — центр города. null — точку назвать нечем. */
@Composable
private fun startLabel(state: TripWizardState, cityIndex: Int): String? {
    val city = state.cities[cityIndex]
    if (city.key in state.starts) return state.startName(city)?.let { stringResource(Res.string.plan_start_from, it) }
    val address = state.addresses[city.point]?.address ?: return stringResource(Res.string.plan_start_center)
    return stringResource(Res.string.plan_start_center_address, address)
}

/** Интересы, для которых в городе не нашлось мест: названы, чтобы пустота не выглядела ошибкой. */
@Composable
private fun Uncovered(state: TripWizardState, cityIndex: Int) {
    val missing = state.plan?.uncoveredInterests?.firstOrNull { it.destinationIndex == cityIndex }?.interests.orEmpty()
    val names = state.categories.value.orEmpty().filter { it.slug in missing }.joinToString(", ") { it.name }
    if (names.isNotEmpty()) Hint(stringResource(Res.string.plan_uncovered, names))
}

@Composable
private fun PlannedDayCard(
    day: PlannedDay,
    title: String,
    start: String?,
    carMayHelp: Boolean,
    onRemove: (String) -> Unit,
) {
    ContentCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (day.stops.isEmpty()) {
                Hint(stringResource(Res.string.plan_day_empty))
                if (carMayHelp) Hint(stringResource(Res.string.plan_try_car))
                return@Column
            }
            if (day.distanceM != null && day.durationMin != null) {
                Hint(stringResource(Res.string.plan_day_summary, formatDistance(day.distanceM), formatDuration(day.durationMin)))
            }
            start?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            for ((stop, travel) in day.stops) {
                travel?.let { Leg(it) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        formatTime(stop.startTime),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.widthIn(min = 48.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(stop.place.name, style = MaterialTheme.typography.titleMedium)
                        Hint(formatDuration(stop.durationMin))
                    }
                    IconButton(onClick = { onRemove(stop.place.id) }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(Res.string.plan_remove, stop.place.name),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            day.returnLeg?.let {
                Leg(it)
                Text(stringResource(Res.string.plan_back), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Дорога между двумя точками дня. */
@Composable
private fun Leg(leg: RouteLeg) {
    Text(
        stringResource(Res.string.plan_leg, formatDistance(leg.distanceM), formatDurationSeconds(leg.durationS)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
