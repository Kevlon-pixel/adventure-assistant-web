package com.tripplanner.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.map.url
import com.tripplanner.model.GeoPoint
import com.tripplanner.res.Res
import com.tripplanner.res.action_close
import com.tripplanner.res.map_sources
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.IconButtonKind
import com.tripplanner.ui.kit.LARGE_TEXT
import com.tripplanner.ui.kit.LightRoute
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.expressions.dsl.asString
import org.maplibre.compose.expressions.dsl.case
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.dsl.switch
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.FeaturesClickHandler
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.LocalMapState
import org.maplibre.compose.map.MapEvent
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.overlay.AttributionLinks
import org.maplibre.compose.overlay.DisappearingCompassButton
import org.maplibre.compose.overlay.DisappearingScaleBar
import org.maplibre.compose.overlay.LocalViewportInsets
import org.maplibre.compose.overlay.MapOverlayScope
import org.maplibre.compose.overlay.attributions
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.DpPadding
import org.maplibre.compose.util.MaplibreComposable
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position

/**
 * Точка на карте.
 *
 * @property label рисуется внутри метки — например, порядковый номер в маршруте
 * @property colors цвета города этой точки; null — общий цвет всего набора меток
 * @property kind вид метки; без подписи это точка, с подписью — остановка маршрута
 */
data class MapMarker(
    val id: String,
    val lat: Double,
    val lon: Double,
    val label: String = "",
    val colors: CityColors? = null,
    val kind: MarkerKind = if (label.isEmpty()) MarkerKind.Dot else MarkerKind.Stop,
)

/**
 * Вид метки на карте.
 *
 * @property size сторона квадрата, в который помещается метка вместе с контуром
 */
enum class MarkerKind(internal val size: Dp) {
    /** Место без номера: круг 20. */
    Dot(24.dp),

    /** Место в маршруте: круг 28 с номером. */
    Stop(32.dp),

    /** Точка старта: белый квадрат 26 с буквой. */
    Start(32.dp),

    /** Выбранный отель: круг 32 со значком. */
    Hotel(36.dp),

    /** Отель, который можно выбрать: белый квадрат 20. */
    HotelOption(24.dp),
}

/** Вид карты, выбранный в настройках. Задаётся один раз в корне приложения. */
val LocalMapStyle = staticCompositionLocalOf { MapStyle.Standard }

/**
 * Карта с маркерами и линией маршрута. Камера сама подстраивается так,
 * чтобы всё показанное помещалось на экране.
 *
 * @param route линия маршрута как список пар [долгота, широта]
 * @param area что показать, пока точек нет; без него видна карта мира
 * @param style вид карты; у поездки с сохранённой картой — тот, в котором она сохранена
 * @param compact карта занимает малую часть экрана: поля вокруг точек меньше, иначе на них
 *   уйдёт почти вся высота
 * @param explore карта для обзора: камера за точками не следует, а стоит там, где её оставил
 *   пользователь; при открытии — над [explore], и о каждом новом положении сообщает ему же
 * @param colors цвета города для линии маршрута и меток, у которых своих цветов нет
 */
@Composable
fun PlannerMap(
    markers: List<MapMarker>,
    modifier: Modifier = Modifier,
    route: List<List<Double>>? = null,
    area: MapArea? = null,
    style: MapStyle = LocalMapStyle.current,
    compact: Boolean = false,
    explore: MapExplore? = null,
    colors: CityColors? = null,
    onMarkerClick: ((String) -> Unit)? = null,
) {
    val shown = colors ?: LocalRouteColors.current.noCity
    val routeJson = remember(route) { route?.takeIf { it.size >= 2 }?.let(::lineGeoJson) }
    val currentOnClick = rememberUpdatedState(onMarkerClick)

    val first = markers.firstOrNull()?.let { GeoPoint(it.lat, it.lon) }
        ?: area?.let { GeoPoint(lat = (it.south + it.north) / 2, lon = (it.west + it.east) / 2) }
    val state = rememberMapState(
        baseStyle = BaseStyle.Uri(style.url),
        initialCameraPosition = if (explore != null) {
            CameraPosition(
                center = Position(longitude = explore.center.lon, latitude = explore.center.lat),
                zoom = explore.zoom,
            )
        } else {
            CameraPosition(
                center = Position(longitude = first?.lon ?: 0.0, latitude = first?.lat ?: 0.0),
                zoom = if (first != null) 13.0 else 1.0,
            )
        },
    ) {
        if (routeJson != null) {
            val routeSource = rememberGeoJsonSource(GeoJsonData.JsonString(routeJson))
            // Подложка под линией отделяет маршрут от дорог того же цвета.
            LineLayer(
                id = "route-casing",
                source = routeSource,
                color = const(shown.mapContour),
                width = const(9.dp),
                cap = const(LineCap.Round),
                join = const(LineJoin.Round),
            )
            LineLayer(
                id = "route",
                source = routeSource,
                color = const(shown.sign),
                width = const(5.dp),
                cap = const(LineCap.Round),
                join = const(LineJoin.Round),
            )
        }
        MarkerLayers(
            markers = markers,
            color = shown.sign,
            labelColor = shown.onSign,
            onClick = { features ->
                val id = (features.firstOrNull()?.properties?.get("id") as? JsonPrimitive)?.content
                val handler = currentOnClick.value
                if (id != null && handler != null) {
                    handler(id)
                    ClickResult.Consume
                } else {
                    ClickResult.Pass
                }
            },
        )
    }

    // Все точки, которые должны попасть в кадр: маркеры и изгибы маршрута.
    val bounds = remember(markers, route, area) {
        val lons = markers.map { it.lon } + route.orEmpty().map { it[0] }
        val lats = markers.map { it.lat } + route.orEmpty().map { it[1] }
        if (lons.isEmpty()) {
            area?.let { listOf(it.west, it.south, it.east, it.north) }
        } else {
            listOf(lons.min(), lats.min(), lons.max(), lats.max())
        }
    }
    val currentExplore = rememberUpdatedState(explore)
    LaunchedEffect(state, explore != null) {
        if (explore == null) return@LaunchedEffect
        // Положение сообщается, когда карта остановилась: во время движения оно меняется каждый кадр.
        snapshotFlow { if (state.isCameraMoving) null else state.viewport }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { viewport ->
                val bounds = viewport.visibleBounds
                val center = viewport.cameraPosition.center
                currentExplore.value?.onMove?.invoke(
                    GeoPoint(lat = center.latitude, lon = center.longitude),
                    viewport.cameraPosition.zoom,
                    MapArea(
                        west = bounds.southwest.longitude,
                        south = bounds.southwest.latitude,
                        east = bounds.northeast.longitude,
                        north = bounds.northeast.latitude,
                    ),
                )
            }
    }
    LaunchedEffect(state, bounds, compact, explore != null) {
        if (explore != null) return@LaunchedEffect
        val (west, south, east, north) = bounds ?: return@LaunchedEffect
        if (west == east && south == north) {
            state.animateCamera(CameraUpdate(center = Position(longitude = west, latitude = south), zoom = 14.0))
        } else {
            state.animateCameraToBounds(
                boundingBox = BoundingBox(west = west, south = south, east = east, north = north),
                // Сверху и снизу отступ больше: там поверх карты лежат кнопка скачивания и строка с источником.
                fit = CameraFit(fitPadding = if (compact) COMPACT_FIT_PADDING else FIT_PADDING),
            )
        }
    }

    MaplibreMap(modifier = modifier, state = state) { MapControls() }
}

/**
 * Обводка линии маршрута. Жёлтая линия на белом не видна, поэтому у неё подложка тёмная.
 *
 * Карта в обеих темах одна и та же, поэтому цвет города на ней тоже один — как у указателя.
 */
private val CityColors.mapContour: Color get() = if (onSign.luminance() > 0.5f) Color.White else onSign

/**
 * Масштаб, компас и источник карты поверх неё. Источник виден всегда; где строке тесно, он открывается значком.
 *
 * @param extraSources чьи ещё данные на карте, кроме самой карты: строки HTML
 */
@Composable
internal fun MapOverlayScope.MapControls(extraSources: List<String> = emptyList()) {
    val state = LocalMapState.current ?: return
    BoxWithConstraints(
        Modifier.matchParentSize().padding(LocalViewportInsets.current)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).padding(8.dp),
    ) {
        DisappearingScaleBar(
            metersPerDp = { state.viewport?.metersPerDpAtCenter ?: 0.0 },
            zoom = { state.cameraPosition.zoom },
            modifier = Modifier.align(Alignment.TopStart),
        )
        DisappearingCompassButton(Modifier.align(Alignment.TopEnd))
        val attributions by remember(state.style) { derivedStateOf { state.style.attributions() } }
        val sources = attributions + extraSources
        if (sources.isEmpty()) return@BoxWithConstraints

        val colors = LocalRouteColors.current
        val fits = maxWidth >= SOURCE_MIN_WIDTH && LocalDensity.current.fontScale < LARGE_TEXT
        var open by rememberSaveable { mutableStateOf(false) }
        val place = Modifier.align(Alignment.BottomEnd)
        if (!fits && !open) {
            val label = stringResource(Res.string.map_sources)
            RouteIconButton(RouteIcons.Info, label, { open = true }, place, kind = IconButtonKind.Surface)
            return@BoxWithConstraints
        }
        Row(
            place.background(colors.bg, if (fits) RouteShapes.Mark else RouteShapes.Control)
                .padding(start = 8.dp, end = if (fits) 8.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AttributionLinks(
                sources,
                Modifier.weight(1f, fill = false).padding(vertical = 2.dp),
                RouteText.t6.copy(color = colors.mut),
                linkStyles = null,
                spacing = 4.dp,
                breakWithinAttribution = true,
            )
            if (!fits) RouteIconButton(RouteIcons.Close, stringResource(Res.string.action_close), { open = false })
        }
    }
}

/** На карте уже этого строка с источником не помещается. */
private val SOURCE_MIN_WIDTH = 324.dp

/**
 * Метки на карте. [color] и [labelColor] — у точек без своих цветов; [idPrefix] различает слои, когда таких
 * наборов на карте несколько.
 */
@Composable
@MaplibreComposable
internal fun MarkerLayers(
    markers: List<MapMarker>,
    color: Color,
    labelColor: Color = Color.White,
    idPrefix: String = "marker",
    onClick: FeaturesClickHandler? = null,
) {
    if (markers.isEmpty()) return
    val looks = remember(markers, color, labelColor) { markers.map { it.look(color, labelColor) } }
    val markersJson = remember(markers, looks) { markersGeoJson(markers, looks) }
    val markerSource = rememberGeoJsonSource(GeoJsonData.JsonString(markersJson))
    // Метки — картинки, нарисованные приложением: шрифт у номеров свой и без сети не пропадает.
    val scale = LocalDensity.current.fontScale.coerceIn(1f, MAX_MARKER_SCALE)
    @Composable
    fun picture(look: MarkerLook) = (look.kind.size * scale).let { image(markerPainter(look, scale), DpSize(it, it)) }
    val images = looks.distinct().map { case(it.key, picture(it)) }
    SymbolLayer(
        id = "${idPrefix}s",
        source = markerSource,
        iconImage = switch(feature["look"].asString(), *images.toTypedArray(), fallback = picture(looks.first())),
        iconAllowOverlap = const(true),
        iconIgnorePlacement = const(true),
        hitPadding = 10.dp,
        onClick = onClick,
    )
}

/** Во сколько раз метка растёт вслед за шрифтом: крупнее она закрыла бы карту. */
private const val MAX_MARKER_SCALE = 1.3f

/** Всё, от чего зависит рисунок метки: у одинаковых картинка одна. */
private data class MarkerLook(val kind: MarkerKind, val label: String, val fill: Color, val on: Color) {
    val key: String get() = "$kind/$label/${fill.value}/${on.value}"
}

private fun MapMarker.look(color: Color, labelColor: Color) =
    MarkerLook(kind, label, colors?.sign ?: color, colors?.onSign ?: labelColor)

@Composable
private fun markerPainter(look: MarkerLook, scale: Float): Painter {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current.density
    val color = if (look.kind == MarkerKind.Start) MARKER_INK else look.on
    val style = RouteText.t4Bold.copy(fontWeight = FontWeight.Black, color = color)
    val icon = if (look.kind == MarkerKind.Hotel) rememberVectorPainter(RouteIcons.Hotel) else null
    return remember(look, scale, density, style, icon) {
        val text = look.label.ifEmpty { null }?.let { measurer.measure(it, style, density = Density(density, scale)) }
        MarkerPainter(look, scale, text, icon)
    }
}

/** Буква на белой метке и рамка соседнего отеля: карта от темы не зависит, и эти цвета тоже. */
private val MARKER_INK = LightRoute.ink
private val MARKER_FRAME = LightRoute.mut

private class MarkerPainter(
    private val look: MarkerLook,
    private val scale: Float,
    private val text: TextLayoutResult?,
    private val icon: Painter?,
) : Painter() {
    override val intrinsicSize: Size = Size.Unspecified

    override fun DrawScope.onDraw() {
        when (look.kind) {
            MarkerKind.Dot -> disc(20.dp)
            MarkerKind.Stop -> disc(28.dp)
            MarkerKind.Hotel -> disc(32.dp)
            // У жёлтого контура на белой метке нет контраста с картой: рамка тёмная, как подложка линии.
            MarkerKind.Start -> square(26.dp, 8.dp, 4.dp, if (look.on.luminance() > 0.5f) look.fill else look.on)
            MarkerKind.HotelOption -> square(20.dp, 6.dp, 3.dp, MARKER_FRAME)
        }
        text?.let { drawText(it, topLeft = Offset((size.width - it.size.width) / 2, (size.height - it.size.height) / 2)) }
        icon?.let {
            val side = 18.dp.toPx() * scale
            translate((size.width - side) / 2, (size.height - side) / 2) {
                with(it) { draw(Size(side, side), colorFilter = ColorFilter.tint(look.on)) }
            }
        }
    }

    private fun DrawScope.disc(diameter: Dp) {
        val radius = diameter.toPx() * scale / 2
        drawCircle(look.fill, radius)
        drawCircle(Color.White, radius, style = Stroke(3.dp.toPx() * scale))
    }

    private fun DrawScope.square(side: Dp, corner: Dp, frame: Dp, color: Color) {
        val px = side.toPx() * scale
        val at = Offset((size.width - px) / 2, (size.height - px) / 2)
        val round = CornerRadius(corner.toPx() * scale)
        drawRoundRect(Color.White, at, Size(px, px), round)
        drawRoundRect(color, at, Size(px, px), round, style = Stroke(frame.toPx() * scale))
    }
}

/**
 * Обзор карты: где она открывается и куда сообщает о своём положении.
 *
 * @property onMove центр, масштаб и видимый участок после того, как карта остановилась
 */
class MapExplore(val center: GeoPoint, val zoom: Double, val onMove: (GeoPoint, Double, MapArea) -> Unit)

/**
 * Карта для выбора точки: метка стоит в центре, карта двигается под ней.
 * Нажатий по карте не нужно — куда указывает метка, там и точка.
 *
 * @param start где карта стоит при открытии
 * @param onMove новое положение метки после сдвига карты
 * @param onLoad загрузилась карта (true) или не смогла (false)
 */
@Composable
fun PointPickerMap(
    start: GeoPoint,
    zoom: Double,
    onMove: (GeoPoint) -> Unit,
    modifier: Modifier = Modifier,
    onLoad: (Boolean) -> Unit = {},
) {
    val state = rememberMapState(
        baseStyle = BaseStyle.Uri(LocalMapStyle.current.url),
        initialCameraPosition = CameraPosition(
            center = Position(longitude = start.lon, latitude = start.lat),
            zoom = zoom,
        ),
    )
    MapLoadEffect(state, onLoad)
    val currentOnMove = rememberUpdatedState(onMove)
    LaunchedEffect(state) {
        // Первое значение — положение при открытии, сдвигом оно не считается.
        snapshotFlow { state.cameraPosition.center }.drop(1).collect { center ->
            currentOnMove.value(GeoPoint(lat = center.latitude, lon = center.longitude))
        }
    }
    Box(modifier) {
        MaplibreMap(modifier = Modifier.fillMaxSize(), state = state) { MapControls() }
        // Булавка сдвинута вверх на половину высоты: в центр карты смотрит её остриё.
        val colors = LocalRouteColors.current.noCity
        Canvas(Modifier.align(Alignment.Center).offset(y = -PICKER_PIN_SIZE / 2).size(PICKER_PIN_SIZE)) {
            drawPin(colors.sign, colors.onSign)
        }
    }
}

/** Булавка с острием в середине нижнего края. */
private fun DrawScope.drawPin(fill: Color, dot: Color) {
    val contour = 3.dp.toPx()
    val r = size.width * 0.36f
    val center = Offset(size.width / 2, r + contour)
    val pin = Path().apply {
        moveTo(center.x, size.height)
        lineTo(center.x - r * 0.87f, center.y + r * 0.5f)
        arcTo(Rect(center, r), 150f, 240f, false)
        close()
    }
    drawPath(pin, Color.White, style = Stroke(contour * 2, join = StrokeJoin.Round))
    drawPath(pin, fill, style = Fill)
    drawCircle(dot, r * 0.36f, center)
}

/**
 * Сообщает, загрузилась ли карта вместе с картинкой: один только её вид мог сохраниться с прошлого
 * раза. Без сети движок об ошибке не говорит, а молча ждёт связи, поэтому ожидание ограничено.
 * Медленная загрузка — не сбой: если карта уже видна или появилась позже, она считается загруженной.
 */
@Composable
internal fun MapLoadEffect(state: MapState, onLoad: (Boolean) -> Unit) {
    val currentOnLoad = rememberUpdatedState(onLoad)
    LaunchedEffect(state) {
        val late = launch {
            delay(LOAD_TIMEOUT_MS)
            while (!state.isMapVisible()) {
                currentOnLoad.value(false)
                delay(VISIBLE_CHECK_MS)
            }
            currentOnLoad.value(true)
        }
        state.events.collect { event ->
            val loaded = when {
                event is MapEvent.StyleLoadFailed -> false
                event == MapEvent.Idle && state.style.loadState == StyleLoadState.Ready -> true
                else -> return@collect
            }
            late.cancel()
            currentOnLoad.value(loaded)
        }
    }
}

/**
 * Нарисована ли сама карта, а не только фон и метки приложения. По паре крупных очертаний,
 * оставшихся от прежнего просмотра, место не найти, поэтому они картой не считаются.
 */
private suspend fun MapState.isMapVisible(): Boolean {
    val layers = style.layers.filter { it.sourceLayer != null }.map { it.id }.toSet()
    if (style.loadState != StyleLoadState.Ready || layers.isEmpty() || viewport == null) return false
    return queryRenderedFeatures(WHOLE_MAP, layers).size >= MIN_VISIBLE_FEATURES
}

/** Сколько ждать карту, прежде чем сказать, что она не загрузилась. */
private const val LOAD_TIMEOUT_MS = 8_000L

/** Как часто проверять, не появилась ли карта после этого. */
private const val VISIBLE_CHECK_MS = 1_000L

private const val MIN_VISIBLE_FEATURES = 20

/** Заведомо больше любого экрана: движок ищет в видимой части. */
private val WHOLE_MAP = DpRect(0.dp, 0.dp, 4000.dp, 4000.dp)

private val PICKER_PIN_SIZE = 40.dp

private val FIT_PADDING = DpPadding(left = 48.dp, top = 84.dp, right = 48.dp, bottom = 80.dp)
private val COMPACT_FIT_PADDING = DpPadding(left = 24.dp, top = 24.dp, right = 24.dp, bottom = 56.dp)

private fun markersGeoJson(markers: List<MapMarker>, looks: List<MarkerLook>): String = buildJsonObject {
    put("type", "FeatureCollection")
    putJsonArray("features") {
        markers.forEachIndexed { index, marker ->
            addJsonObject {
                put("type", "Feature")
                putJsonObject("geometry") {
                    put("type", "Point")
                    putJsonArray("coordinates") {
                        add(marker.lon)
                        add(marker.lat)
                    }
                }
                putJsonObject("properties") {
                    put("id", marker.id)
                    put("look", looks[index].key)
                }
            }
        }
    }
}.toString()

private fun lineGeoJson(coordinates: List<List<Double>>): String = buildJsonObject {
    put("type", "Feature")
    putJsonObject("properties") {}
    putJsonObject("geometry") {
        put("type", "LineString")
        putJsonArray("coordinates") {
            for (point in coordinates) {
                addJsonArray {
                    add(point[0])
                    add(point[1])
                }
            }
        }
    }
}.toString()
