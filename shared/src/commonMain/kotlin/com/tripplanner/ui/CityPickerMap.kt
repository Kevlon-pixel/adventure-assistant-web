package com.tripplanner.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MapStyle
import com.tripplanner.map.url
import com.tripplanner.model.Destination
import com.tripplanner.model.GeoPoint
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.LocalRouteColors
import kotlin.math.max
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.MapStyleState
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.Geometry
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position

// Слои с названиями стран, областей и городов у видов карты зовутся по-разному, а берут данные
// из одного слоя тайлов — по нему они и находятся.
private const val PLACE_LAYER = "place"
private val WATER_LAYERS = setOf("water_name", "waterway")

/** Что из подписей карты считается городом; страны, области и районы — нет. */
private val SETTLEMENTS = setOf("city", "town", "village", "hamlet")

/** Названия в порядке предпочтения: по ним подписана карта, их же понимает поиск на сервере. */
private val NAME_KEYS = listOf("name:ru", "name:en", "name")

/** Насколько можно промахнуться мимо подписи. */
private val TAP_REACH = 24.dp

/** Ближе этого карта к выбранному городу не подъезжает сама: соседние города остаются на виду. */
private const val FOCUS_ZOOM = 8.0

/** С этого масштаба названия стран уже мешают городам: движок ставит их первыми. */
private const val COUNTRIES_MAX_ZOOM = 4.5

private const val DARK_LABEL_COLOR = "#C9D0D5"

private const val GEONAMES_HTML = "<a href=\"https://www.geonames.org/\">GeoNames (CC BY 4.0)</a>"

/**
 * Карта мира, на которой выбирают города: нажатие сообщает точку и подпись под пальцем.
 *
 * @param colors цвета городов в том же порядке: одинаковы с их строками под картой
 * @param pick предложенный город или точка: метка без номера, в поездке их ещё нет
 * @param camera где карта открывается
 * @param focus куда её перевести; о выполненном сообщает [onFocusShown]
 * @param insets что закрыто поверх карты: центр и подпись источников держатся в видимой части
 * @param onLoad загрузилась карта (true) или не смогла (false)
 * @param onTap точка и название; название null — нажали мимо подписей городов
 */
@Composable
internal fun CityPickerMap(
    cities: List<Destination>,
    colors: List<CityColors>,
    pick: CityPick?,
    camera: MapCamera,
    focus: MapFocus?,
    insets: PaddingValues,
    onFocusShown: () -> Unit,
    onLoad: (Boolean) -> Unit,
    onMove: (MapCamera) -> Unit,
    onTap: (GeoPoint, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = LocalMapStyle.current
    val pickColors = LocalRouteColors.current.noCity
    val plates = cities.mapIndexed { index, city ->
        CityPlate(city.key, city.point, rememberCityLabel(city.name, index + 1, colors[index]))
    } + listOfNotNull(pick?.let { CityPlate(PICK_ID, it.point, rememberCityLabel(it.label, null, pickColors)) })
    val zoom = remember { mutableDoubleStateOf(camera.zoom) }
    val state = rememberMapState(
        baseStyle = BaseStyle.Uri(style.url),
        initialCameraPosition = CameraPosition(center = camera.center.position(), zoom = camera.zoom),
    ) {
        CityPlates(plates, zoom.doubleValue)
    }
    LaunchedEffect(state) { snapshotFlow { state.cameraPosition.zoom }.collect { zoom.doubleValue = it } }
    LaunchedEffect(state, style, state.style.loadState) {
        if (state.style.loadState == StyleLoadState.Ready) state.style.showCityNames(bright = style == MapStyle.Dark)
    }
    MapLoadEffect(state, onLoad)

    val currentOnMove = rememberUpdatedState(onMove)
    LaunchedEffect(state) {
        snapshotFlow { if (state.isCameraMoving) null else state.viewport?.cameraPosition }.filterNotNull().collect {
            currentOnMove.value(MapCamera(it.center.point(), it.zoom))
        }
    }
    LaunchedEffect(state, focus) {
        if (focus == null) return@LaunchedEffect
        val zoom = focus.zoom ?: max(state.cameraPosition.zoom, FOCUS_ZOOM)
        state.animateCamera(CameraUpdate(center = focus.point.position(), zoom = zoom))
        onFocusShown()
    }

    val scope = rememberCoroutineScope()
    val currentOnTap = rememberUpdatedState(onTap)
    val interactions = remember(state) {
        MapInteractions {
            // Поворот и наклон при выборе города только сбивают.
            camera {
                rotate { enabled = false }
                pitch { enabled = false }
            }
            callbacks {
                click {
                    onEvent { event ->
                        val touched = event.position?.point()
                        if (touched != null) {
                            scope.launch {
                                val label = state.settlementAt(event.screenOffset)
                                currentOnTap.value(label?.point ?: touched, label?.name)
                            }
                        }
                        ClickResult.Consume
                    }
                }
            }
        }
    }
    MaplibreMap(modifier = modifier, state = state, viewportInsets = insets, interactions = interactions) {
        // Названия городов — из справочника GeoNames: его лицензия требует указать источник.
        MapControls(listOf(GEONAMES_HTML))
    }
}

private const val PICK_ID = "pick"

/** Название у метки: пока город ищут, подписывать её нечем. */
private val CityPick.label: String
    get() = when (this) {
        is CityPick.Found -> city.name
        is CityPick.Unnamed -> name
        is CityPick.Loading, is CityPick.Failed -> ""
    }

private class SettlementLabel(val name: String, val point: GeoPoint)

/** Город, на подпись которого нажали, либо ближайший к нажатию в пределах [TAP_REACH]. */
private suspend fun MapState.settlementAt(at: DpOffset): SettlementLabel? {
    val layers = style.layers.filter { it.sourceLayer == PLACE_LAYER }.map { it.id }.toSet()
    // Подписей в этом виде карты нет — или он ещё не загрузился.
    if (layers.isEmpty()) return null
    queryRenderedFeatures(at, layers).firstNotNullOfOrNull { it.settlement() }?.let { return it }
    val reach = DpRect(at.x - TAP_REACH, at.y - TAP_REACH, at.x + TAP_REACH, at.y + TAP_REACH)
    return queryRenderedFeatures(reach, layers).mapNotNull { it.settlement() }.minByOrNull { label ->
        screenLocationFromPosition(label.point.position())?.let { (it - at).getDistanceSquared() } ?: Float.MAX_VALUE
    }
}

private fun DpOffset.getDistanceSquared(): Float = x.value * x.value + y.value * y.value

private fun Feature<Geometry, JsonObject?>.settlement(): SettlementLabel? {
    val point = (geometry as? Point)?.coordinates?.point() ?: return null
    if (text("class") !in SETTLEMENTS) return null
    return NAME_KEYS.firstNotNullOfOrNull(::text)?.let { SettlementLabel(it, point) }
}

private fun Feature<Geometry, JsonObject?>.text(key: String): String? =
    (properties?.get(key) as? JsonPrimitive)?.contentOrNull?.ifBlank { null }

/**
 * Подписывает карту по-русски и освобождает место городам: области скрыты, страны видны, только
 * пока карта далеко. Английское название — раньше местного: иероглифы на карте не рисуются.
 *
 * @param bright высветлить подписи: в тёмном виде карты они почти сливаются с фоном
 */
private fun MapStyleState.showCityNames(bright: Boolean) {
    val names = buildJsonArray {
        add("coalesce")
        for (key in NAME_KEYS) {
            addJsonArray {
                add("get")
                add(key)
            }
        }
    }
    for (layer in layers) {
        val labels = layer.takeIf { it.type == "symbol" }?.asMutable ?: continue
        if (labels.sourceLayer in WATER_LAYERS) labels.setLayoutProperty("text-field", names)
        if (labels.sourceLayer != PLACE_LAYER) continue
        labels.setLayoutProperty("text-field", names)
        if (bright) labels.setPaintProperty("text-color", JsonPrimitive(DARK_LABEL_COLOR))
        if ("state" in layer.id) labels.setLayoutProperty("visibility", JsonPrimitive("none"))
        if ("country" in layer.id) labels.setRootProperty("maxzoom", JsonPrimitive(COUNTRIES_MAX_ZOOM))
    }
}

private fun GeoPoint.position() = Position(longitude = lon, latitude = lat)

private fun Position.point() = GeoPoint(lat = latitude, lon = longitude)
