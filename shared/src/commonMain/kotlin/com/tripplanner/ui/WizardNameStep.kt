package com.tripplanner.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MAX_TRIP_TITLE_LENGTH
import com.tripplanner.data.symbolCount
import com.tripplanner.res.Res
import com.tripplanner.res.input_limit
import com.tripplanner.res.name_empty_hint
import com.tripplanner.res.name_title
import com.tripplanner.res.trip_edit_title
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.kit.FieldError
import com.tripplanner.ui.kit.RouteField
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRow
import org.jetbrains.compose.resources.stringResource

/** Последний шаг: название — предложенное по городам или своё — и что именно сохранится. */
@Composable
internal fun NameStep(state: TripWizardState, model: TripWizardViewModel) {
    val start = state.start ?: return
    val end = state.lastDay ?: start
    val places = if (state.fill == TripFill.Auto && !state.withoutPlan) state.plannedDays.sumOf { it.stops.size } else 0
    WizardPage(state, stringResource(Res.string.name_title), model) { modifier ->
        WizardOptions(modifier) {
            RouteField(
                value = state.title,
                onValueChange = model::setTitle,
                label = stringResource(Res.string.trip_edit_title),
                hint = if (state.title.symbolCount() < MAX_TRIP_TITLE_LENGTH) {
                    null
                } else {
                    stringResource(Res.string.input_limit, MAX_TRIP_TITLE_LENGTH)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Column {
                RouteRow(
                    formatDateRange(start, end),
                    subtitle = daysCount(state.length ?: 1),
                    icon = RouteIcons.Calendar,
                    tile = true,
                    inset = 0.dp,
                )
                for (stay in state.stays) {
                    RouteRow(
                        stay.city.name,
                        subtitle = state.startName(stay.city),
                        icon = when (state.starts[stay.city.key]?.kind) {
                            TripWizardViewModel.HOTEL -> RouteIcons.Hotel
                            TripWizardViewModel.POINT -> RouteIcons.Pin
                            else -> RouteIcons.Architecture
                        },
                        tile = true,
                        inset = 0.dp,
                    )
                }
                if (places > 0) RouteRow(placesCount(places), icon = RouteIcons.Pin, tile = true, inset = 0.dp)
            }
            state.cities.firstNotNullOfOrNull(state::addressSource)?.let { SourceNote(it) }
            if (places == 0) Hint(stringResource(Res.string.name_empty_hint))
            state.saveError?.let { FieldError(it.resolve(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
    }
}
