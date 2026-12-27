package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tripplanner.ui.WEEKDAYS_SHORT
import com.tripplanner.ui.daysCount
import kotlinx.datetime.LocalDate

/** Станция-день на указателе и толщина линии маршрута. */
private val STATION = 36.dp
private val ROAD = 6.dp

/** Расстояние между серединами соседних станций. */
private val STEP = 50.dp

/** Больше стольких дней подряд сворачиваются в две станции с числом дней между ними. */
private const val MAX_STATIONS = 6

/** Радиус поворота линии и её расстояние от края карточки до середины. */
private val TURN = 16.dp
private val ROAD_EDGE = 3.dp

/** Цветной указатель с рамкой: страница места. */
@Composable
fun SignPlate(
    colors: CityColors,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    OnSign(colors) {
        Column(
            modifier
                .fillMaxWidth()
                .clip(RouteShapes.Card)
                .background(colors.sign)
                .padding(4.dp)
                .border(LINE, colors.onSign, RouteShapes.Control)
                .padding(12.dp),
            content = content,
        )
    }
}

/**
 * Карточка поездки: название, даты и дни на одной линии. Города стоят один под другим, а линия из
 * последнего дня одного сворачивает в первый день следующего; цвета сменяются ровно под её серединой.
 * Нажимается вся карточка.
 *
 * Флаг один перед датами, если страна у всех городов общая; иначе у каждого города свой.
 *
 * @param details вторая строка: даты и число мест
 * @param cities дни по городам, из [cityDays]
 */
@Composable
fun TripSign(
    title: String,
    details: String,
    cities: List<CityDays>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val road = remember(cities) { RoadPlaces() }
    val oneCountry = cities.map { it.countryCode }.distinct().singleOrNull()
    Column(
        modifier
            .fillMaxWidth()
            .clip(RouteShapes.Card)
            .onPlaced { road.root = it }
            .drawBehind { drawRoad(cities, road) }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        cities.forEachIndexed { index, city ->
            OnSign(city.colors) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .onPlaced { road.placePart(index, it) }
                        .padding(start = PART_START, top = 16.dp, end = PART_END, bottom = 20.dp),
                ) {
                    if (index == 0) {
                        RouteTitle(title, style = RouteText.t1, fit = true)
                        WithFlag(oneCountry, RouteText.t4Bold, Modifier.padding(top = 4.dp)) {
                            Text(details.withHardSpaces(), style = RouteText.t4Bold)
                        }
                    }
                    // Город, которым названа вся поездка, второй раз не пишется.
                    val name = city.city?.takeUnless { cities.size == 1 && it.equals(title.trim(), ignoreCase = true) }
                    if (name != null) {
                        WithFlag(
                            city.countryCode.takeIf { oneCountry == null },
                            RouteText.t3,
                            Modifier.padding(top = if (index == 0) 10.dp else 0.dp),
                        ) { RouteTitle(name, style = RouteText.t3, fit = true) }
                    }
                    Stations(city, road, index, Modifier.padding(top = if (name == null) 14.dp else 8.dp))
                }
            }
        }
    }
}

/** Поля части города: линия у левого края не должна касаться станций. */
private val PART_START = 20.dp
private val PART_END = 16.dp

@Composable
private fun WithFlag(countryCode: String?, style: TextStyle, modifier: Modifier, text: @Composable () -> Unit) {
    Row(modifier) {
        FirstLine(style) { CountryFlag(countryCode, Modifier.padding(end = 8.dp), small = true) }
        text()
    }
}

/** Помещается ли ряд станций в ширину [room]. Нет — от него остаются две крайние. */
internal fun fitsStations(room: Dp, count: Int): Boolean =
    count <= MAX_STATIONS && STATION + STEP * (count - 1) <= room

@Composable
private fun Stations(city: CityDays, road: RoadPlaces, index: Int, modifier: Modifier) {
    val color = city.colors.onSign
    val line = Modifier.drawBehind {
        // Линия идёт между серединами крайних станций, сами станции закрывают её концы.
        val inset = STATION.toPx() / 2
        val top = (STATION - ROAD).toPx() / 2
        if (city.days.size > 1) drawRect(color, Offset(inset, top), Size(size.width - inset * 2, ROAD.toPx()))
    }

    @Composable
    fun station(day: Int) = Station(
        city.days[day],
        city.colors,
        Modifier
            .then(if (day == 0) Modifier.onPlaced { road.placeStation(index, first = true, it) } else Modifier)
            .then(if (day == city.days.lastIndex) Modifier.onPlaced { road.placeStation(index, first = false, it) } else Modifier),
    )

    // Даты уже названы в строке под заголовком, поэтому диктор станции не перечисляет.
    BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics {}) {
        if (fitsStations(maxWidth, city.days.size)) {
            Row(line, horizontalArrangement = Arrangement.spacedBy(STEP - STATION)) {
                city.days.indices.forEach { station(it) }
            }
        } else {
            Row(line.fillMaxWidth()) {
                station(0)
                Box(Modifier.weight(1f).height(STATION), contentAlignment = Alignment.Center) {
                    LimitedFontScale {
                        Text(
                            daysCount(city.days.size).withHardSpaces(),
                            Modifier.background(city.colors.sign).padding(horizontal = 8.dp),
                            style = RouteText.t5Bold,
                            maxLines = 1,
                        )
                    }
                }
                station(city.days.lastIndex)
            }
        }
    }
}

@Composable
private fun Station(date: LocalDate, colors: CityColors, modifier: Modifier) {
    LimitedFontScale {
        Column(
            modifier = modifier.width(STATION),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(Modifier.size(STATION).background(colors.onSign, CircleShape), contentAlignment = Alignment.Center) {
                Text("${date.day}", style = RouteText.t3Number, color = colors.sign)
            }
            Text(WEEKDAYS_SHORT[date.dayOfWeek.ordinal], style = RouteText.t5)
        }
    }
}

/** Где на карточке стоят части городов и их крайние станции: по ним рисуются заливки и повороты линии. */
private class RoadPlaces {
    var root: LayoutCoordinates? = null
    val tops = mutableStateMapOf<Int, Float>()
    val first = mutableStateMapOf<Int, Offset>()
    val last = mutableStateMapOf<Int, Offset>()

    fun placePart(index: Int, place: LayoutCoordinates) {
        val root = root ?: return
        tops[index] = root.localPositionOf(place, Offset.Zero).y
    }

    /** Середина круга станции, а не всей станции с днём недели. */
    fun placeStation(index: Int, first: Boolean, place: LayoutCoordinates) {
        val root = root ?: return
        val half = place.size.width / 2f
        (if (first) this.first else last)[index] = root.localPositionOf(place, Offset(half, half))
    }
}

/**
 * Заливка следующего города начинается по середине линии, поверх ложится сама линия. По краям линия идёт
 * вплотную к карточке, поэтому граница цветов нигде не открыта.
 */
private fun DrawScope.drawRoad(cities: List<CityDays>, places: RoadPlaces) {
    val r = TURN.toPx()
    val left = ROAD_EDGE.toPx()
    val right = size.width - left
    drawRect((cities.firstOrNull() ?: return).colors.sign)
    for (i in 1..cities.lastIndex) {
        val y = places.tops[i] ?: return
        val fill = Path().apply {
            moveTo(size.width, y - r)
            lineTo(right, y - r)
            turnDownLeft(right, y, r)
            lineTo(left + r, y)
            turnLeftDown(left, y, r)
            lineTo(0f, y + r)
            lineTo(0f, size.height)
            lineTo(size.width, size.height)
            close()
        }
        drawPath(fill, cities[i].colors.sign)
    }
    val stroke = Stroke(ROAD.toPx())
    for (i in 1..cities.lastIndex) {
        val y = places.tops[i] ?: return
        val from = places.last[i - 1] ?: return
        val to = places.first[i] ?: return
        val (color, next) = cities[i - 1].colors.onSign to cities[i].colors.onSign
        val out = Path().apply {
            moveTo(from.x, from.y)
            lineTo(right - r, from.y)
            arcTo(rect(right - 2 * r, from.y, r), -90f, 90f, false)
            lineTo(right, y - r)
            turnDownLeft(right, y, r)
        }
        // Линия одного цвета рисуется целиком, иначе на стыке двух кусков виден шов.
        val into = if (color == next) out else Path().apply { moveTo(right - r, y) }
        into.apply {
            lineTo(left + r, y)
            turnLeftDown(left, y, r)
            lineTo(left, to.y - r)
            arcTo(rect(left, to.y - 2 * r, r), 180f, -90f, false)
            lineTo(to.x, to.y)
        }
        drawPath(out, color, style = stroke)
        if (into !== out) drawPath(into, next, style = stroke)
    }
}

private fun rect(left: Float, top: Float, r: Float) =
    Rect(left, top, left + 2 * r, top + 2 * r)

/** Из вертикали вниз у правого края в горизонталь влево по высоте [y]. */
private fun Path.turnDownLeft(right: Float, y: Float, r: Float) = arcTo(rect(right - 2 * r, y - 2 * r, r), 0f, 90f, false)

/** Из горизонтали влево по высоте [y] в вертикаль вниз у левого края. */
private fun Path.turnLeftDown(left: Float, y: Float, r: Float) = arcTo(rect(left, y, r), -90f, -90f, false)
