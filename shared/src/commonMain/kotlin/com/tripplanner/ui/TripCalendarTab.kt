package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tripplanner.model.PlannedItem
import com.tripplanner.res.Res
import com.tripplanner.res.calendar_next_month
import com.tripplanner.res.calendar_open_plan
import com.tripplanner.res.calendar_previous_month
import com.tripplanner.res.day_number
import com.tripplanner.res.plan_tab_read_failed
import com.tripplanner.res.plan_tab_reopen
import com.tripplanner.res.trip_day_city
import com.tripplanner.ui.kit.CityDays
import com.tripplanner.ui.kit.DayMark
import com.tripplanner.ui.kit.LARGE_TEXT
import com.tripplanner.ui.kit.MonthGrid
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.isHugeText
import com.tripplanner.ui.kit.topLine
import com.tripplanner.ui.kit.withHardSpaces
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.stringResource

/**
 * Календарь поездки: сетка месяца с линией поездки, а под ней — события выбранного дня по времени.
 * Выбранный день общий с планом и картой.
 */
@Composable
internal fun CalendarTab(
    state: TripState,
    cities: List<CityDays>,
    onSelectDay: (Int) -> Unit,
    onOpenPlace: (String) -> Unit,
    onOpenPlan: () -> Unit,
) {
    val days = state.days
    val months = remember(days) { tripMonths(days) }
    val date = days[state.day]
    var savedMonth by rememberSaveable { mutableIntStateOf(months.indexOf(date.monthStart())) }
    // Поездку могли сократить, пока экран был закрыт.
    val month = savedMonth.coerceIn(months.indices)
    val events = state.dayItems?.let(::byTime)

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
        item(key = "month") {
            Column {
                MonthHeader(
                    title = months[month].monthYear(),
                    onPrevious = if (month > 0) ({ savedMonth = month - 1 }) else null,
                    onNext = if (month < months.lastIndex) ({ savedMonth = month + 1 }) else null,
                )
                TripMonth(months[month], state, cities, onSelectDay)
            }
        }
        item(key = "day") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).padding(top = 12.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    RouteTitle(date.weekdayDayMonth(), style = RouteText.t3)
                    val number = stringResource(Res.string.day_number, state.day + 1)
                    val city = state.dayCities.getOrNull(state.day)?.name
                    Hint(if (city == null) number else stringResource(Res.string.trip_day_city, number, city))
                }
                RouteTextButton(stringResource(Res.string.calendar_open_plan), onOpenPlan)
            }
        }
        if (events == null) {
            item(key = "loading") {
                SkeletonOrProblem(
                    problem = Problem(
                        stringResource(Res.string.plan_tab_read_failed),
                        stringResource(Res.string.plan_tab_reopen),
                    ),
                ) { PlannedItemsSkeleton() }
            }
        } else if (events.isEmpty()) {
            item(key = "empty") { EmptyDay() }
        } else {
            items(events, key = { it.item.id }) { planned ->
                // У пункта не из каталога карточки нет — он открывается в плане дня.
                EventRow(planned, onClick = { planned.place?.let { onOpenPlace(it.id) } ?: onOpenPlan() })
            }
        }
    }
}

/** Название месяца и стрелки; null — в эту сторону у поездки месяцев больше нет, стрелка не рисуется. */
@Composable
private fun MonthHeader(title: String, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = ARROW).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Место под стрелку остаётся и без неё: название не прыгает при перелистывании.
        Box(Modifier.size(ARROW)) {
            onPrevious?.let { RouteIconButton(RouteIcons.Left, stringResource(Res.string.calendar_previous_month), it) }
        }
        RouteTitle(title, Modifier.weight(1f).semantics { heading() }, RouteText.t2, textAlign = TextAlign.Center)
        Box(Modifier.size(ARROW)) {
            onNext?.let { RouteIconButton(RouteIcons.Right, stringResource(Res.string.calendar_next_month), it) }
        }
    }
}

private val ARROW = 44.dp

/** Месяц с линией поездки: цвета городов те же, что в ленте дней. Точка под числом — в этот день есть места. */
@Composable
private fun TripMonth(month: LocalDate, state: TripState, cities: List<CityDays>, onSelectDay: (Int) -> Unit) {
    val days = state.days
    val placesByDay = remember(state.items) { state.items.orEmpty().groupingBy { it.item.dayIndex }.eachCount() }
    fun city(day: Int) = cities.last { it.firstDay <= day }
    MonthGrid(
        month = month,
        onPick = { onSelectDay(days.indexOf(it)) },
        canPick = { it in days },
        describe = { date ->
            // Точку и цвет линии не услышать: то же самое говорится словами.
            val day = days.indexOf(date)
            val places = placesByDay[day] ?: 0
            listOfNotNull(
                date.dayMonth(),
                if (day < 0) null else city(day).city,
                placesCount(places).takeIf { places > 0 },
            ).joinToString()
        },
    ) { date ->
        val day = days.indexOf(date)
        if (day < 0) {
            null
        } else {
            val colors = city(day).colors
            DayMark(
                color = colors.line,
                onColor = colors.onLine,
                selected = day == state.day,
                before = day > 0,
                after = day < days.lastIndex,
                dot = day in placesByDay,
            )
        }
    }
}

/** Событие дня: время начала, название и длительность — что задано. */
@Composable
private fun EventRow(planned: PlannedItem, onClick: () -> Unit) {
    val time = planned.item.startTime?.let(::formatTime)
    val duration = planned.item.durationMin?.let { formatDuration(it).withHardSpaces() }
    val huge = isHugeText
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = ScreenPadding)
            .topLine()
            .heightIn(min = 44.dp)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!huge) {
            // Место под время остаётся и без него: названия стоят на одной оси.
            val width = timeColumnWidth(if (LocalDensity.current.fontScale >= LARGE_TEXT) 80.dp else 60.dp)
            Text(time.orEmpty(), Modifier.width(width).alignByBaseline(), style = RouteText.time, softWrap = false)
        }
        Column(Modifier.weight(1f).alignByBaseline()) {
            if (huge && time != null) Text(time, style = RouteText.time)
            planned.title?.let { RouteTitle(it, style = RouteText.t3) }
        }
        duration?.let { Text(it, Modifier.alignByBaseline(), style = RouteText.t5Bold) }
    }
}

private fun LocalDate.monthStart(): LocalDate = LocalDate(year, month, 1)

/** Месяцы, на которые приходится поездка, — первыми числами по порядку. */
internal fun tripMonths(days: List<LocalDate>): List<LocalDate> = days.map { it.monthStart() }.distinct()

/** Недели месяца, с понедельника; null — клетка соседнего месяца. */
internal fun monthWeeks(month: LocalDate): List<List<LocalDate?>> {
    val first = month.monthStart()
    val dates = tripDays(first, first.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY))
    return (List(first.dayOfWeek.ordinal) { null } + dates).chunked(7).map { week -> week + List(7 - week.size) { null } }
}

/** События дня по времени начала; места без времени — в конце, в порядке плана. */
internal fun byTime(items: List<PlannedItem>): List<PlannedItem> =
    items.sortedWith(compareBy(nullsLast()) { it.item.startTime })
