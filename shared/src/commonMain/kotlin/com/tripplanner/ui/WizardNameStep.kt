package com.tripplanner.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.tripplanner.data.MAX_TRIP_TITLE_LENGTH
import com.tripplanner.res.Res
import com.tripplanner.res.name_empty_hint
import com.tripplanner.res.name_title
import com.tripplanner.res.trip_edit_title
import com.tripplanner.ui.base.resolve
import org.jetbrains.compose.resources.stringResource

/** Последний шаг: название — предложенное по городам или своё — и что именно сохранится. */
@Composable
internal fun NameStep(state: TripWizardState, model: TripWizardViewModel) {
    val start = state.start ?: return
    val end = state.lastDay ?: start
    val places = if (state.fill == TripFill.Auto && !state.withoutPlan) state.plannedDays.sumOf { it.stops.size } else 0
    WizardPage(state, stringResource(Res.string.name_title), model) { modifier ->
        WizardOptions(modifier) {
            OutlinedTextField(
                value = state.title,
                onValueChange = model::setTitle,
                label = { Text(stringResource(Res.string.trip_edit_title)) },
                supportingText = limitHint(state.title, MAX_TRIP_TITLE_LENGTH),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            ContentCard(Modifier.fillMaxWidth()) {
                SettingsRow(Icons.Default.DateRange, formatDateRange(start, end), daysCount(state.length ?: 1))
                for (stay in state.stays) {
                    RowDivider()
                    SettingsRow(CityIcon, stay.city.name, state.startName(stay.city))
                }
                if (places > 0) {
                    RowDivider()
                    SettingsRow(Icons.Default.Place, placesCount(places))
                }
            }
            state.cities.filter { it.key in state.starts }.firstNotNullOfOrNull(state::addressSource)?.let { SourceNote(it) }
            if (places == 0) Hint(stringResource(Res.string.name_empty_hint))
            state.saveError?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error) }
        }
    }
}
