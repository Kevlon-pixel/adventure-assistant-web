package com.tripplanner.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.map.url
import com.tripplanner.model.GeoPoint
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
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.expressions.dsl.asString
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.FeaturesClickHandler
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.MapEvent
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.DpPadding
import org.maplibre.compose.util.MaplibreComposable
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position

/** Точка на карте. [label] рисуется внутри маркера — например, порядковый номер в маршруте. */
data class MapMarker(val id: String, val lat: Double, val lon: Double, val label: String = "")

/** Вид карты, выбранный в настройках. Задаётся один раз в корне приложения. */
val LocalMapStyle = staticCompositionLocalOf { MapStyle.Standard }

// Шрифт должен быть в каждом виде карты: в сохранённый участок попадают только шрифты его стиля,
// а этим подписаны номера точек. Обычное начертание есть во всех видах, полужирного в тёмном нет.
private val LABEL_FONT = listOf("Noto Sans Regular")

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
    onMarkerClick: ((String) -> Unit)? = null,
) {
    val markerColor = MaterialTheme.colorScheme.primary
    val routeColor = MaterialTheme.colorScheme.tertiary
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
            // Светлая подложка под линией отделяет маршрут от дорог того же цвета.
            LineLayer(
                id = "route-casing",
                source = routeSource,
                color = const(Color.White),
                width = const(8.dp),
                cap = const(LineCap.Round),
                join = const(LineJoin.Round),
            )
            LineLayer(
                id = "route",
                source = routeSource,
                color = const(routeColor),
                width = const(5.dp),
                cap = const(LineCap.Round),
                join = const(LineJoin.Round),
            )
        }
        MarkerLayers(
            markers = markers,
            color = markerColor,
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
                // Снизу отступ больше: там поверх карты лежит строка с указанием источника данных.
                fit = CameraFit(fitPadding = if (compact) COMPACT_FIT_PADDING else FIT_PADDING),
            )
        }
    }

    MaplibreMap(modifier = modifier, state = state)
}

/** Точки кружками с подписью внутри. [idPrefix] различает слои, когда таких наборов на карте несколько. */
@Composable
@MaplibreComposable
internal fun MarkerLayers(
    markers: List<MapMarker>,
    color: Color,
    labelColor: Color = Color.White,
    idPrefix: String = "marker",
    onClick: FeaturesClickHandler? = null,
) {
    val markersJson = remember(markers) { markersGeoJson(markers) }
    val markerSource = rememberGeoJsonSource(GeoJsonData.JsonString(markersJson))
    CircleLayer(
        id = "${idPrefix}s",
        source = markerSource,
        radius = const(11.dp),
        color = const(color),
        strokeColor = const(Color.White),
        strokeWidth = const(2.dp),
        hitPadding = 10.dp,
        onClick = onClick,
    )
    SymbolLayer(
        id = "$idPrefix-labels",
        source = markerSource,
        textField = feature["label"].asString().cast(),
        textFont = const(LABEL_FONT),
        textSize = const(0.8.em),
        textColor = const(labelColor),
        textAllowOverlap = const(true),
        textIgnorePlacement = const(true),
    )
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
        MaplibreMap(modifier = Modifier.fillMaxSize(), state = state)
        // Значок сдвинут вверх на половину высоты: в центр карты смотрит его остриё.
        Icon(
            Icons.Default.LocationOn,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.Center).size(PICKER_PIN_SIZE).offset(y = -PICKER_PIN_SIZE / 2),
        )
    }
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

private val FIT_PADDING = DpPadding(left = 48.dp, top = 56.dp, right = 48.dp, bottom = 80.dp)
private val COMPACT_FIT_PADDING = DpPadding(left = 24.dp, top = 24.dp, right = 24.dp, bottom = 56.dp)

private fun markersGeoJson(markers: List<MapMarker>): String = buildJsonObject {
    put("type", "FeatureCollection")
    putJsonArray("features") {
        for (marker in markers) {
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
                    put("label", marker.label)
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
