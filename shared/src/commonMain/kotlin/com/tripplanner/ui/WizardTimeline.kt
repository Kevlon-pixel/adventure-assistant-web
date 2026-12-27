package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tripplanner.model.RouteLeg
import com.tripplanner.model.TravelProfile
import com.tripplanner.res.Res
import com.tripplanner.res.plan_change_duration
import com.tripplanner.res.plan_remove
import com.tripplanner.res.plan_return
import com.tripplanner.res.plan_return_hint
import com.tripplanner.res.plan_travel
import com.tripplanner.res.trip_start_point
import com.tripplanner.res.wizard_return_time
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.LARGE_TEXT
import com.tripplanner.ui.kit.LimitedFontScale
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.isHugeText
import com.tripplanner.ui.kit.withHardSpaces
import kotlin.math.roundToInt
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

// Лента одного дня готового плана: время, линия цвета города и места на ней. Размеры — из раздела 6 макета.

private val STATION = 32.dp
private val STATION_DISC = 24.dp
private val RAIL = 6.dp
private val ROAD_HEIGHT = 40.dp
private val ACTION = 44.dp

/**
 * День по порядку: выход, места с дорогой между ними и возвращение.
 *
 * @param start как назвать точку старта; null — она не выбрана или назвать её нечем
 * @param startIcon значок точки старта
 */
@Composable
internal fun DayTimeline(
    day: PlannedDay,
    start: String?,
    startIcon: ImageVector,
    colors: CityColors,
    profile: TravelProfile,
    onDuration: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp)) {
        if (start != null || day.stops.firstOrNull()?.travel != null) {
            TimelineRow(day.beginTime, station = { StartStation(startIcon, colors) }) {
                RouteTitle(start ?: stringResource(Res.string.trip_start_point), style = RouteText.t3)
            }
        }
        day.stops.forEachIndexed { index, planned ->
            val (stop, travel, time, duration) = planned
            if (travel != null) Road(travel, profile, colors) else if (index > 0) Gap(colors)
            val last = index == day.stops.lastIndex && day.returnLeg == null
            TimelineRow(
                time = time,
                modifier = if (last) Modifier else Modifier.rail(),
                station = { PlaceStation(index + 1, duration, colors) },
                action = {
                    RouteIconButton(
                        RouteIcons.Close, stringResource(Res.string.plan_remove, stop.place.name), { onRemove(stop.place.id) },
                    )
                },
            ) {
                RouteTitle(stop.place.name, style = RouteText.t3)
                VisitDuration(duration, stop.place.name) { onDuration(stop.place.id) }
            }
        }
        day.returnLeg?.let { leg ->
            Road(leg, profile, colors)
            TimelineRow(day.returnTime, station = { StartStation(startIcon, colors) }) {
                RouteTitle(stringResource(Res.string.plan_return), style = RouteText.t3)
                val about = when {
                    start == null -> stringResource(Res.string.wizard_return_time).takeIf { day.returnTime != null }
                    day.returnTime == null -> start
                    else -> stringResource(Res.string.plan_return_hint, start)
                }
                about?.let { Hint(it) }
            }
        }
    }
}

/** Ширина колонки времени; с очень крупным шрифтом её нет, время стоит над названием. */
private val timeWidth: Dp
    @Composable get() = when {
        isHugeText -> 0.dp
        LocalDensity.current.fontScale >= LARGE_TEXT -> timeColumnWidth(66.dp)
        else -> timeColumnWidth(56.dp)
    }

/** Где от левого края ленты проходит ось линии. */
private val railAxis: Dp
    @Composable get() = timeWidth.let { if (it > 0.dp) it + 8.dp else it } + STATION / 2

/** Общая сетка строк: первая строка времени, станция и первая строка названия стоят на одной оси. */
@Composable
private fun TimelineRow(
    time: LocalTime?,
    station: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
    text: @Composable ColumnScope.() -> Unit,
) {
    val timeStyle = RouteText.time
    val nameStyle = RouteText.t3
    val above = isHugeText && time != null
    val width = timeWidth
    val density = LocalDensity.current
    val timeLine = with(density) { timeStyle.lineHeight.toDp() }
    val nameLine = with(density) { nameStyle.lineHeight.toDp() }
    val firstLine = if (above) timeLine else nameLine
    // Крупная строка выше станции: тогда ось опускается вместе с ней.
    val axis = maxOf(STATION, firstLine, if (width > 0.dp) timeLine else 0.dp) / 2
    Row(modifier.fillMaxWidth()) {
        if (width > 0.dp) {
            Box(Modifier.padding(top = axis - timeLine / 2, end = 8.dp).width(width), contentAlignment = Alignment.TopEnd) {
                time?.let { Text(formatTime(it), style = timeStyle, maxLines = 1, softWrap = false) }
            }
        }
        Box(Modifier.padding(top = axis - STATION / 2)) { station() }
        Column(Modifier.weight(1f).padding(start = 10.dp, top = axis - firstLine / 2)) {
            if (above) Text(formatTime(time), style = timeStyle)
            text()
        }
        Box(Modifier.width(ACTION).offset(y = axis - ACTION / 2)) { action() }
    }
}

/** Нейтральная линия под цветной частью, когда название выше неё. */
@Composable
private fun Modifier.rail(): Modifier {
    val color = LocalRouteColors.current.line
    val axis = railAxis
    return drawBehind {
        val x = axis.toPx()
        drawLine(color, Offset(x, STATION.toPx() / 2), Offset(x, size.height), RAIL.toPx())
    }
}

@Composable
private fun PlaceStation(number: Int, minutes: Int, colors: CityColors) {
    Box(
        Modifier.width(STATION).height(stayHeight(minutes)).background(colors.line, RoundedCornerShape(STATION / 2)).padding(top = 4.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.size(STATION_DISC).background(colors.onLine, CircleShape), contentAlignment = Alignment.Center) {
            LimitedFontScale {
                Text("$number", style = RouteText.t4Bold.copy(fontWeight = FontWeight.Black), color = colors.line)
            }
        }
    }
}

@Composable
private fun StartStation(icon: ImageVector, colors: CityColors) {
    Box(
        Modifier.size(STATION).border(4.dp, colors.line, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) { RouteIcon(icon, null, size = 16.dp) }
}

/** Дорога между двумя точками дня: точки на линии, время и расстояние рядом. */
@Composable
private fun Road(leg: RouteLeg, profile: TravelProfile, colors: CityColors) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = ROAD_HEIGHT).dots(colors)
            .padding(start = railAxis + STATION / 2 + 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Hint(
            stringResource(
                Res.string.plan_travel,
                formatDurationSeconds(leg.durationS),
                stringResource(profile.byWhat),
                formatDistance(leg.distanceM),
            ),
        )
    }
}

/** Дорога, которую сервер не считал: место перед следующим убрали. */
@Composable
private fun Gap(colors: CityColors) {
    Box(Modifier.fillMaxWidth().height(ROAD_HEIGHT).dots(colors))
}

@Composable
private fun Modifier.dots(colors: CityColors): Modifier {
    val axis = railAxis
    return drawBehind {
        val radius = 3.dp.toPx()
        // По 3 dp от станций; шаг подогнан так, чтобы точек вышло целое число.
        val first = 3.dp.toPx() + radius
        val length = size.height - first * 2
        val steps = (length / 12.dp.toPx()).roundToInt().coerceAtLeast(1)
        for (step in 0..steps) drawCircle(colors.line, radius, Offset(axis.toPx(), first + length * step / steps))
    }
}

/** Время посещения; нажатие открывает его выбор. Область нажатия выше самой строки и заходит на соседние. */
@Composable
private fun VisitDuration(minutes: Int, place: String, onClick: () -> Unit) {
    val style = RouteText.t5Bold
    Row(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val overhang = if (placeable.height > 44.dp.roundToPx()) {
                    0
                } else {
                    ((placeable.height - style.lineHeight.roundToPx()) / 2).coerceAtLeast(0)
                }
                layout(placeable.width, placeable.height - overhang * 2) { placeable.place(0, -overhang) }
            }
            .clickable(
                onClickLabel = stringResource(Res.string.plan_change_duration, place),
                role = Role.Button,
                onClick = onClick,
            )
            .heightIn(min = 44.dp).widthIn(min = 44.dp).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RouteIcon(RouteIcons.Clock, null, size = 16.dp)
        Text(
            formatDuration(minutes).withHardSpaces(),
            style = style,
            textDecoration = TextDecoration.Underline,
        )
    }
}
