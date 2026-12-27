package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.tripplanner.res.Res
import com.tripplanner.res.kit_first_day
import com.tripplanner.res.kit_last_day
import com.tripplanner.ui.WEEKDAYS_SHORT
import com.tripplanner.ui.dayMonth
import com.tripplanner.ui.monthWeeks
import com.tripplanner.ui.monthYear
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.stringResource

/**
 * Вид дня в сетке месяца.
 *
 * @property color цвет линии и кольца
 * @property onColor число на залитом круге
 * @property selected круг залит, иначе — кольцо
 * @property before линия приходит слева
 * @property after линия уходит вправо
 * @property dot точка под числом: в этот день что-то есть
 */
@Immutable
data class DayMark(
    val color: Color,
    val onColor: Color,
    val selected: Boolean = false,
    val before: Boolean = false,
    val after: Boolean = false,
    val dot: Boolean = false,
)

/**
 * Сетка одного месяца с понедельника; семь столбцов делят ширину поровну, поэтому воскресенье видно
 * всегда. Поля по бокам свои.
 *
 * @param month любой день месяца
 * @param canPick нажимается ли день
 * @param mark вид дня; null — просто число
 * @param describe что сказать о дне экранному диктору; по умолчанию число и месяц
 * @param state чем день особенный: «Первый день»
 */
@Composable
fun MonthGrid(
    month: LocalDate,
    onPick: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    canPick: (LocalDate) -> Boolean = { true },
    describe: (LocalDate) -> String = { it.dayMonth() },
    state: (LocalDate) -> String? = { null },
    mark: (LocalDate) -> DayMark?,
) {
    val colors = LocalRouteColors.current
    val weeks = remember(month) { monthWeeks(month) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val margin = if (maxWidth < NARROW_SCREEN) 6.dp else 12.dp
        LimitedFontScale {
            Column(Modifier.padding(horizontal = margin)) {
                Row(Modifier.clearAndSetSemantics {}) {
                    for (weekday in WEEKDAYS_SHORT) {
                        Box(Modifier.weight(1f).height(28.dp), contentAlignment = Alignment.Center) {
                            Text(weekday, style = RouteText.t5, color = colors.mut, maxLines = 1)
                        }
                    }
                }
                for (week in weeks) {
                    Row {
                        for (date in week) {
                            Box(Modifier.weight(1f).height(MIN_TOUCH)) {
                                if (date != null) {
                                    val enabled = canPick(date)
                                    Day(date, mark(date), enabled, describe(date), state(date)) { onPick(date) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Уже этого — самый узкий экран: поля и шаги меньше. */
internal val NARROW_SCREEN = 340.dp

@Composable
private fun Day(date: LocalDate, mark: DayMark?, enabled: Boolean, label: String, state: String?, onClick: () -> Unit) {
    val colors = LocalRouteColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(MIN_TOUCH)
            .drawBehind {
                if (mark == null) return@drawBehind
                val from = if (mark.before) 0f else size.width / 2
                val to = if (mark.after) size.width else size.width / 2
                val thick = 6.dp.toPx()
                if (to > from) drawRect(mark.color, Offset(from, (size.height - thick) / 2), Size(to - from, thick))
            }
            .clip(RouteShapes.Control)
            .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .clearAndSetSemantics {
                contentDescription = label
                state?.let { stateDescription = it }
                if (mark != null) selected = mark.selected
                if (enabled) {
                    role = Role.Button
                    onClick { onClick(); true }
                } else {
                    disabled()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val circle = when {
            mark == null -> Modifier
            mark.selected -> Modifier.size(32.dp).background(mark.color, CircleShape)
            else -> Modifier.size(32.dp).background(colors.bg, CircleShape).border(3.dp, mark.color, CircleShape)
        }
        Box(circle, contentAlignment = Alignment.Center) {
            Text(
                "${date.day}",
                style = if (mark == null) RouteText.t4 else RouteText.t4Number,
                color = when {
                    mark?.selected == true -> mark.onColor
                    mark != null || enabled -> colors.ink
                    else -> colors.mut
                },
                maxLines = 1,
            )
        }
        if (mark?.dot == true) {
            Box(
                Modifier.align(Alignment.BottomCenter).size(12.dp).background(colors.bg, CircleShape)
                    .padding(2.dp).background(colors.ink, CircleShape),
            )
        }
    }
}

/**
 * Что выбрано после нажатия на [date]: первое нажатие ставит первый день, второе — последний. День раньше
 * первого или нажатие при выбранных обоих начинает выбор заново.
 */
internal fun pickRange(start: LocalDate?, end: LocalDate?, date: LocalDate): Pair<LocalDate, LocalDate?> =
    if (start == null || end != null || date < start) date to null else start to date

/**
 * Выбор первого и последнего дня поездки: месяцы один под другим.
 *
 * @param onChange новый выбор; второй день null — ждём последний день
 * @param canPick какие дни можно выбрать. Прошедшие запрещает экран, оставляя начало уже идущей поездки
 * @param firstMonth любой день первого показанного месяца
 * @param lastMonth любой день последнего
 */
@Composable
fun RangeCalendar(
    start: LocalDate?,
    end: LocalDate?,
    onChange: (start: LocalDate, end: LocalDate?) -> Unit,
    canPick: (LocalDate) -> Boolean,
    firstMonth: LocalDate,
    lastMonth: LocalDate,
    modifier: Modifier = Modifier,
    list: LazyListState = rememberRangeCalendarState(start, firstMonth),
    contentPadding: PaddingValues = PaddingValues(bottom = 24.dp),
) {
    val colors = LocalRouteColors.current
    val firstDay = stringResource(Res.string.kit_first_day)
    val lastDay = stringResource(Res.string.kit_last_day)
    LazyColumn(modifier.fillMaxWidth(), list, contentPadding) {
        items(monthsBetween(firstMonth, lastMonth) + 1, key = { it }) { index ->
            val month = remember(firstMonth, index) { firstMonth.plus(index, DateTimeUnit.MONTH) }
            RouteTitle(
                month.monthYear(),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                RouteText.t2,
            )
            MonthGrid(
                month = month,
                onPick = { date ->
                    val (from, to) = pickRange(start, end, date)
                    onChange(from, to)
                },
                canPick = canPick,
                describe = { "${it.dayMonth()} ${it.year}" },
                state = { date ->
                    listOfNotNull(firstDay.takeIf { date == start }, lastDay.takeIf { date == end })
                        .joinToString().ifEmpty { null }
                },
            ) { date ->
                val until = end ?: start
                if (start == null || until == null || date !in start..until) {
                    null
                } else {
                    DayMark(
                        color = colors.act,
                        onColor = colors.onAct,
                        selected = date == start || date == until,
                        before = date > start,
                        after = date < until,
                    )
                }
            }
        }
    }
}

/** Календарь открывается на месяце начала поездки. */
@Composable
fun rememberRangeCalendarState(start: LocalDate?, firstMonth: LocalDate): LazyListState =
    rememberLazyListState(start?.let { monthsBetween(firstMonth, it).coerceAtLeast(0) } ?: 0)

internal fun monthsBetween(from: LocalDate, to: LocalDate): Int =
    (to.year - from.year) * 12 + to.month.ordinal - from.month.ordinal
