package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MAX_TRIP_DAYS
import com.tripplanner.res.Res
import com.tripplanner.res.trip_edit_too_long
import com.tripplanner.res.when_dates
import com.tripplanner.res.when_dates_change
import com.tripplanner.res.when_dates_hint
import com.tripplanner.res.when_days_title
import com.tripplanner.res.when_fewer_days
import com.tripplanner.res.when_last_day_hint
import com.tripplanner.res.when_more_days
import com.tripplanner.res.when_title
import com.tripplanner.res.when_too_few
import kotlinx.datetime.daysUntil
import org.jetbrains.compose.resources.stringResource

/**
 * Шаг «Когда?»: календарь, а если городов несколько — потом и дни по городам.
 * На повёрнутом экране вопрос и кнопка стоят сбоку, календарю остаётся вся высота.
 */
@Composable
internal fun WhenStep(state: TripWizardState, model: TripWizardViewModel) {
    @Composable
    fun content(modifier: Modifier) {
        if (state.showsCalendar) Calendar(state, model, modifier) else CityDays(state, model, modifier)
    }
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            if (maxWidth > maxHeight) {
                Row {
                    Column(Modifier.width(WIZARD_SIDE_WIDTH).fillMaxHeight()) {
                        WizardHeader(state, stringResource(Res.string.when_title), model::back)
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            if (state.showsCalendar) {
                                DatesSummary(state)
                                DatesProblem(state)
                            }
                        }
                        WizardNextButton(state, model::next, Modifier.padding(16.dp))
                    }
                    content(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column {
                    WizardHeader(state, stringResource(Res.string.when_title), model::back)
                    if (state.showsCalendar) DatesSummary(state)
                    content(Modifier.weight(1f).fillMaxWidth())
                    if (state.showsCalendar) DatesProblem(state)
                    WizardNextButton(state, model::next, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                }
            }
        }
    }
}

/**
 * Выбранные даты словами. Строк всегда две: иначе календарь сдвигался бы под пальцем
 * между первой и второй датой.
 */
@Composable
private fun DatesSummary(state: TripWizardState) {
    val start = state.start
    val end = state.end
    Column(
        Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            if (start == null) stringResource(Res.string.when_dates) else formatDateRange(start, end ?: start),
            style = MaterialTheme.typography.titleLarge,
        )
        Hint(
            when {
                start == null -> stringResource(Res.string.when_dates_hint)
                end == null -> stringResource(Res.string.when_last_day_hint)
                else -> daysCount(start.daysUntil(end) + 1)
            },
        )
    }
}

/** Почему с такими датами дальше нельзя. Пока не выбран последний день, говорить об этом рано. */
@Composable
private fun DatesProblem(state: TripWizardState) {
    val length = state.length
    val text = when {
        state.end == null || length == null -> return
        state.tooLong -> stringResource(Res.string.trip_edit_too_long, MAX_TRIP_DAYS)
        state.tooFewDays ->
            stringResource(Res.string.when_too_few, citiesCount(state.cities.size), daysCount(length))
        else -> return
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 16.dp).padding(top = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Calendar(state: TripWizardState, model: TripWizardViewModel, modifier: Modifier) {
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = state.start?.toPickerMillis(),
        initialSelectedEndDateMillis = state.end?.toPickerMillis(),
        initialDisplayedMonthMillis = (state.start ?: remember { today() }).toPickerMillis(),
    )
    LaunchedEffect(picker) {
        snapshotFlow { picker.selectedStartDateMillis to picker.selectedEndDateMillis }.collect { (start, end) ->
            model.setDates(start?.let(::pickerMillisToDate), end?.let(::pickerMillisToDate))
        }
    }
    ContentCard(modifier.padding(horizontal = 16.dp)) {
        DateRangePicker(
            state = picker,
            title = null,
            headline = null,
            showModeToggle = false,
            colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

/** Сколько дней провести в каждом городе: сумма всегда равна длине поездки. */
@Composable
private fun CityDays(state: TripWizardState, model: TripWizardViewModel, modifier: Modifier) {
    val stays = state.stays
    val days = stays.map { it.days }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.start != null) {
            ContentCard(Modifier.fillMaxWidth()) {
                SettingsRow(
                    icon = Icons.Default.DateRange,
                    title = formatDateRange(state.start, state.end ?: state.start),
                    subtitle = stringResource(Res.string.when_dates_change, daysCount(days.sum())),
                    onClick = model::editDates,
                )
            }
        }
        Text(
            stringResource(Res.string.when_days_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 8.dp),
        )
        stays.forEachIndexed { index, stay ->
            StayCard(
                number = index + 1,
                stay = stay,
                canAdd = shiftDay(days, index, more = true) != null,
                canRemove = shiftDay(days, index, more = false) != null,
                onChange = { more -> model.changeDays(index, more) },
            )
        }
    }
}

@Composable
private fun StayCard(number: Int, stay: CityStay, canAdd: Boolean, canRemove: Boolean, onChange: (more: Boolean) -> Unit) {
    val name = stay.city.name

    @Composable
    fun city(modifier: Modifier) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CityNumber(number)
            Column {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Hint(formatDayRange(stay.start, stay.end))
            }
        }
    }

    @Composable
    fun counter() {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DayButton(MinusIcon, stringResource(Res.string.when_fewer_days, name), canRemove) { onChange(false) }
            Text(
                daysCount(stay.days),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 76.dp).padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            DayButton(Icons.Default.Add, stringResource(Res.string.when_more_days, name), canAdd) { onChange(true) }
        }
    }

    ContentCard(Modifier.fillMaxWidth()) {
        // С крупным шрифтом название города и счётчик дней в одну строку не помещаются.
        if (LocalDensity.current.fontScale > LARGE_FONT_SCALE) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                city(Modifier.fillMaxWidth())
                counter()
            }
        } else {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                city(Modifier.weight(1f).padding(end = 8.dp))
                counter()
            }
        }
    }
}

@Composable
private fun DayButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(icon, contentDescription = label)
    }
}
