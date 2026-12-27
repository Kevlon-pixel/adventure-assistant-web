package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MAX_TRIP_DAYS
import com.tripplanner.res.Res
import com.tripplanner.res.trip_edit_too_long
import com.tripplanner.res.when_change
import com.tripplanner.res.when_dates
import com.tripplanner.res.when_dates_hint
import com.tripplanner.res.when_days_title
import com.tripplanner.res.when_fewer_days
import com.tripplanner.res.when_last_day_hint
import com.tripplanner.res.when_more_days
import com.tripplanner.res.when_past
import com.tripplanner.res.when_title
import com.tripplanner.res.when_too_few
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.FieldError
import com.tripplanner.ui.kit.NumberDisc
import com.tripplanner.ui.kit.PinnedBar
import com.tripplanner.ui.kit.RangeCalendar
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteStepper
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.bottomLine
import kotlinx.datetime.LocalDate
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
                        PinnedBar { WizardNextButton(state, model::next) }
                    }
                    content(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column {
                    WizardHeader(state, stringResource(Res.string.when_title), model::back)
                    if (state.showsCalendar) DatesSummary(state)
                    content(Modifier.weight(1f).fillMaxWidth())
                    if (state.showsCalendar) DatesProblem(state)
                    PinnedBar { WizardNextButton(state, model::next) }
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
        Modifier.fillMaxWidth().padding(horizontal = ScreenPadding, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        RouteTitle(
            if (start == null) stringResource(Res.string.when_dates) else formatDateRange(start, end ?: start),
            style = RouteText.t3,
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
        state.startsInPast -> stringResource(Res.string.when_past)
        state.end == null || length == null -> return
        state.tooLong -> stringResource(Res.string.trip_edit_too_long, MAX_TRIP_DAYS)
        state.tooFewDays ->
            stringResource(Res.string.when_too_few, citiesCount(state.cities.size), daysCount(length))
        else -> return
    }
    FieldError(
        text,
        Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Поездка не начинается раньше сегодняшнего дня. */
internal fun TripWizardState.canPick(date: LocalDate): Boolean = today != null && date >= today

/** До этого месяца можно пролистать календарь. */
private val LAST_MONTH = LocalDate(2100, 12, 1)

@Composable
private fun Calendar(state: TripWizardState, model: TripWizardViewModel, modifier: Modifier) {
    val today = state.today ?: return
    // Прошедшие даты в календаре не отмечены: первое же нажатие начинает выбор заново.
    val start = state.start?.takeUnless { state.startsInPast }
    RangeCalendar(
        start = start,
        end = if (start != null) state.end else null,
        onChange = model::setDates,
        canPick = state::canPick,
        firstMonth = today,
        lastMonth = LAST_MONTH,
        modifier = modifier,
    )
}

/** Сколько дней провести в каждом городе: сумма всегда равна длине поездки. */
@Composable
private fun CityDays(state: TripWizardState, model: TripWizardViewModel, modifier: Modifier) {
    val stays = state.stays
    val days = stays.map { it.days }
    val colors = state.cityPalette
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        if (state.start != null) {
            RouteRow(
                formatDateRange(state.start, state.end ?: state.start),
                onClick = model::editDates,
                subtitle = stringResource(Res.string.when_change, daysCount(days.sum())),
                icon = RouteIcons.Calendar,
                tile = true,
                arrow = true,
            )
        }
        RouteTitle(
            stringResource(Res.string.when_days_title),
            Modifier.padding(start = ScreenPadding, end = ScreenPadding, top = 16.dp, bottom = 4.dp).semantics { heading() },
            RouteText.t3,
        )
        stays.forEachIndexed { index, stay ->
            StayRow(
                number = index + 1,
                stay = stay,
                colors = colors[index],
                onLess = shiftDay(days, index, more = false)?.let { { model.changeDays(index, more = false) } },
                onMore = shiftDay(days, index, more = true)?.let { { model.changeDays(index, more = true) } },
            )
        }
    }
}

/** @param onLess и [onMore] — null, когда убавить или прибавить нельзя */
@Composable
private fun StayRow(number: Int, stay: CityStay, colors: CityColors, onLess: (() -> Unit)?, onMore: (() -> Unit)?) {
    val name = stay.city.name

    @Composable
    fun city(modifier: Modifier) = CityHeading(name, formatDayRange(stay.start, stay.end), number, colors, modifier)

    @Composable
    fun counter() {
        RouteStepper(
            daysCount(stay.days),
            stringResource(Res.string.when_fewer_days, name),
            stringResource(Res.string.when_more_days, name),
            onLess = onLess,
            onMore = onMore,
            compact = true,
        )
    }

    val row = Modifier.fillMaxWidth().bottomLine(ScreenPadding).heightIn(min = 60.dp)
        .padding(horizontal = ScreenPadding, vertical = 8.dp)
    // С крупным шрифтом название города и счётчик дней рядом не помещаются.
    if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) {
        Column(row, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            city(Modifier.fillMaxWidth())
            counter()
        }
    } else {
        Row(row, verticalAlignment = Alignment.CenterVertically) {
            city(Modifier.weight(1f).padding(end = 8.dp))
            counter()
        }
    }
}

/** Город с номером его цвета и строкой о нём. [number] — null, если город один. */
@Composable
internal fun CityHeading(name: String, hint: String, number: Int?, colors: CityColors, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        number?.let { NumberDisc(it, colors) }
        Column(Modifier.weight(1f)) {
            RouteTitle(name, Modifier.semantics { heading() }, RouteText.t3)
            Hint(hint)
        }
    }
}
