package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.ui.WEEKDAYS_SHORT
import com.tripplanner.ui.dayMonth

private val DAY_WIDTH = 52.dp
private val SELECTED_DAY = 36.dp

/**
 * Лента дней поездки: станции на линии цвета города, над ними его название. Выбранный день стоит по
 * середине, если до края есть куда прокрутить.
 *
 * @param selected номер выбранного дня поездки, с нуля
 */
@Composable
fun DayRibbon(cities: List<CityDays>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var center by remember { mutableStateOf<Float?>(null) }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(center, scroll.viewportSize) {
        val target = ((center ?: return@LaunchedEffect) - scroll.viewportSize / 2f).toInt()
        // При открытии лента сразу стоит на месте, а к новому дню подъезжает.
        if (opened) scroll.animateScrollTo(target) else scroll.scrollTo(target)
        opened = true
    }
    Row(
        modifier
            .fillMaxWidth()
            .bottomLine()
            .horizontalScroll(scroll)
            .onPlaced { root = it }
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 4.dp)
            .selectableGroup(),
    ) {
        cities.forEachIndexed { index, city ->
            Column(Modifier.width(IntrinsicSize.Max)) {
                LimitedFontScale {
                    Text(city.city.orEmpty(), Modifier.padding(start = 10.dp, end = 8.dp), style = RouteText.t5Bold, maxLines = 1)
                }
                Row(
                    Modifier.padding(top = 4.dp).fillMaxWidth().drawBehind {
                        val half = DAY_WIDTH.toPx() / 2
                        val from = if (index == 0) half else 0f
                        val to = if (index == cities.lastIndex) half + (city.days.size - 1) * half * 2 else size.width
                        drawRect(city.colors.line, Offset(from, 15.dp.toPx()), Size(to - from, 6.dp.toPx()))
                    },
                ) {
                    city.days.forEachIndexed { i, date ->
                        val day = city.firstDay + i
                        RibbonDay(
                            number = date.day,
                            weekday = WEEKDAYS_SHORT[date.dayOfWeek.ordinal],
                            label = listOfNotNull(date.dayMonth(), city.city).joinToString(),
                            colors = city.colors,
                            selected = day == selected,
                            onClick = { onSelect(day) },
                            modifier = if (day == selected) {
                                Modifier.onPlaced { place ->
                                    root?.let { center = it.localPositionOf(place, Offset(place.size.width / 2f, 0f)).x }
                                }
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RibbonDay(
    number: Int,
    weekday: String,
    label: String,
    colors: CityColors,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val theme = LocalRouteColors.current
    LimitedFontScale {
        Column(
            modifier = modifier
                .width(DAY_WIDTH)
                .clip(RouteShapes.MenuItem)
                .selectable(selected, role = Role.RadioButton, onClick = onClick)
                .semantics { contentDescription = label },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(SELECTED_DAY), contentAlignment = Alignment.Center) {
                val circle = if (selected) {
                    Modifier.size(SELECTED_DAY).background(colors.line, CircleShape)
                } else {
                    Modifier.size(32.dp).background(theme.bg, CircleShape).border(3.dp, colors.line, CircleShape)
                }
                Box(circle, contentAlignment = Alignment.Center) {
                    Text("$number", style = RouteText.t3Number, color = if (selected) colors.onLine else theme.ink)
                }
            }
            Text(weekday, style = RouteText.t5, color = if (selected) theme.ink else theme.mut)
        }
    }
}
