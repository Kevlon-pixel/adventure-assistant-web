package com.tripplanner.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tripplanner.model.GeoPoint
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.LimitedFontScale
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteText
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.util.MaplibreComposable

// Метки карт мастера рисует само приложение: у карты нет ни его шрифта, ни табличек.

/** Табличка города на карте: [label] держится остриём за [point]. */
internal class CityPlate(val id: String, val point: GeoPoint, val label: CityLabel)

private val PLATE_HEIGHT = 32.dp

/** Насколько табличка отстоит от города: на высоту острия. */
private val POINTER = 6.dp

/** Белый контур вокруг метки. */
private val OUTLINE = 2.dp
private val DISC = 22.dp

/**
 * Рисунок таблички: название, а у добавленного города ещё и номер. Полное имя читает строка под картой,
 * поэтому сама табличка с крупным шрифтом растёт мало.
 */
@Immutable
internal class CityLabel(
    private val name: TextLayoutResult,
    private val number: TextLayoutResult?,
    private val colors: CityColors,
    private val density: Density,
) {
    val width: Dp = with(density) { name.size.width.toDp() } + if (number == null) 22.dp else 40.dp

    /** @param below табличка под городом, а остриё смотрит вверх */
    fun painter(below: Boolean): Painter = object : Painter() {
        override val intrinsicSize: Size
            get() = with(density) { Size((width + OUTLINE * 2).toPx(), (PLATE_HEIGHT + POINTER + OUTLINE * 2).toPx()) }

        override fun DrawScope.onDraw() {
            val edge = OUTLINE.toPx()
            val pointer = POINTER.toPx()
            val top = if (below) edge + pointer else edge
            val plate = Rect(edge, top, size.width - edge, top + PLATE_HEIGHT.toPx())
            val base = if (below) plate.top else plate.bottom
            val tip = if (below) base - pointer else base + pointer
            val shape = Path().apply {
                addRoundRect(RoundRect(plate, CornerRadius(8.dp.toPx())))
                op(
                    this,
                    Path().apply {
                        moveTo(center.x - pointer, base)
                        lineTo(center.x, tip)
                        lineTo(center.x + pointer, base)
                        close()
                    },
                    PathOperation.Union,
                )
            }
            // Контур ложится под заливку: видна только его внешняя половина.
            drawPath(shape, Color.White, style = Stroke(edge * 2, join = StrokeJoin.Round))
            drawPath(shape, colors.sign)
            var x = plate.left + 11.dp.toPx()
            if (number != null) {
                val disc = Offset(plate.left + PLATE_HEIGHT.toPx() / 2, plate.center.y)
                drawCircle(colors.onSign, DISC.toPx() / 2, disc)
                drawText(number, colors.sign, disc - Offset(number.size.width / 2f, number.size.height / 2f))
                x = plate.left + 31.dp.toPx()
            }
            drawText(name, colors.onSign, Offset(x, plate.center.y - name.size.height / 2f))
        }
    }

    override fun equals(other: Any?): Boolean = other is CityLabel && name.layoutInput == other.name.layoutInput &&
        number?.layoutInput == other.number?.layoutInput && colors == other.colors

    override fun hashCode(): Int = name.layoutInput.hashCode()
}

/** @param number null — город ещё только предложен */
@Composable
internal fun rememberCityLabel(name: String, number: Int?, colors: CityColors): CityLabel {
    lateinit var label: CityLabel
    LimitedFontScale {
        val measurer = rememberTextMeasurer()
        val style = RouteText.t4Bold.copy(fontWeight = FontWeight.Black)
        val density = LocalDensity.current
        label = remember(name, number, colors, style, density) {
            CityLabel(
                measurer.measure(name, style, softWrap = false, maxLines = 1),
                number?.let { measurer.measure("$it", style, softWrap = false, maxLines = 1) },
                colors,
                density,
            )
        }
    }
    return label
}

/** Таблички городов. Если две накладываются, нижняя уходит под свой город. */
@Composable
@MaplibreComposable
internal fun CityPlates(plates: List<CityPlate>, zoom: Double) {
    val below = platesBelow(plates.map { it.point to it.label.width.value }, zoom)
    plates.forEachIndexed { index, plate ->
        key(plate.id) {
            val under = below[index]
            val painter = remember(plate.label, under) { plate.label.painter(under) }
            SymbolLayer(
                id = "city-${plate.id}",
                source = rememberGeoJsonSource(GeoJsonData.JsonString(remember(plate.id, plate.point) { pointsGeoJson(listOf(plate.id to plate.point)) })),
                iconImage = image(painter),
                iconAnchor = const(if (under) SymbolAnchor.Top else SymbolAnchor.Bottom),
                iconAllowOverlap = const(true),
                iconIgnorePlacement = const(true),
            )
        }
    }
}

/**
 * Каким табличкам встать под свой город, чтобы не закрыть соседнюю. Карта на этом шаге не поворачивается,
 * поэтому расстояние на экране считается из координат и масштаба.
 *
 * @param plates место и ширина таблички
 */
internal fun platesBelow(plates: List<Pair<GeoPoint, Float>>, zoom: Double): List<Boolean> {
    val world = MAP_TILE * 2.0.pow(zoom)
    val spots = plates.map { (point, _) -> point.lon / 360 * world to mercator(point.lat) * world }
    return plates.indices.map { i ->
        plates.indices.any { j ->
            val down = spots[i].second - spots[j].second
            i != j && (down > 0 || down == 0.0 && i > j) && down < PLATE_HEIGHT.value + POINTER.value &&
                abs(spots[i].first - spots[j].first) < (plates[i].second + plates[j].second) / 2
        }
    }
}

/** Ширина мира на нулевом масштабе карты. */
private const val MAP_TILE = 512

/** Широта в проекции карты, в долях ширины мира; к югу растёт. */
private fun mercator(lat: Double): Double = 0.5 - ln(tan(PI / 4 + lat * PI / 360)) / (2 * PI)

/** Точки карты; у каждой свой id, чтобы узнать, на какую нажали. */
internal fun pointsGeoJson(points: List<Pair<String, GeoPoint>>): String = buildJsonObject {
    put("type", "FeatureCollection")
    putJsonArray("features") {
        for ((id, point) in points) {
            addJsonObject {
                put("type", "Feature")
                putJsonObject("properties") { put("id", id) }
                putJsonObject("geometry") {
                    put("type", "Point")
                    putJsonArray("coordinates") {
                        add(point.lon)
                        add(point.lat)
                    }
                }
            }
        }
    }
}.toString()

/** Размер метки выбранного отеля вместе с контуром. */
internal val HOTEL_MARK = 35.dp

/** Метка выбранного отеля: значок на квадрате цвета города. */
@Composable
internal fun rememberHotelMark(colors: CityColors): Painter {
    val icon = rememberVectorPainter(RouteIcons.Hotel)
    return remember(icon, colors) {
        object : Painter() {
            override val intrinsicSize = Size.Unspecified

            override fun DrawScope.onDraw() {
                val edge = 1.5.dp.toPx()
                val box = Size(size.width - edge * 2, size.height - edge * 2)
                val round = CornerRadius(10.dp.toPx())
                drawRoundRect(colors.sign, Offset(edge, edge), box, round)
                drawRoundRect(Color.White, Offset(edge, edge), box, round, Stroke(edge * 2))
                val side = 18.dp.toPx()
                translate((size.width - side) / 2, (size.height - side) / 2) {
                    with(icon) { draw(Size(side, side), colorFilter = ColorFilter.tint(colors.onSign)) }
                }
            }
        }
    }
}
