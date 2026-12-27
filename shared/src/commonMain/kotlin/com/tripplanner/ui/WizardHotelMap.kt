package com.tripplanner.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.tripplanner.map.url
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Hotel
import com.tripplanner.res.Res
import com.tripplanner.res.hotel_back
import com.tripplanner.res.hotel_back_to_list
import com.tripplanner.res.hotel_choose
import com.tripplanner.res.hotel_chosen
import com.tripplanner.res.hotel_map_failed
import com.tripplanner.res.start_hotel_title
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.ScreenPadding
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.Position

/** Отель на карте: где он стоит и какие отели списка рядом. Без карты выбрать его тоже можно. */
@Composable
internal fun HotelOnMap(state: TripWizardState, hotel: Hotel, model: TripWizardViewModel) {
    var mapFailed by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val fromList = state.startMode == StartMode.Hotel
    WizardPage(
        state,
        stringResource(Res.string.start_hotel_title),
        model,
        bottom = {
            Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) { HotelText(hotel) }
            if (hotel.id == state.chosenHotel?.hotelId) {
                ChosenMark(stringResource(Res.string.hotel_chosen))
            } else {
                RouteButton(stringResource(Res.string.hotel_choose), { model.startFrom(hotel) }, Modifier.fillMaxWidth())
            }
            RouteButton(
                stringResource(if (fromList) Res.string.hotel_back_to_list else Res.string.hotel_back),
                model::closeHotel,
                Modifier.fillMaxWidth(),
                ButtonKind.Second,
            )
        },
    ) { modifier ->
        Column(modifier) {
            if (mapFailed) {
                MapFailure(
                    stringResource(Res.string.hotel_map_failed),
                    onRetry = {
                        mapFailed = false
                        attempt++
                    },
                    modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp),
                )
            }
            // Сам движок неудавшуюся карту не перезагружает: повтор создаёт её заново.
            key(attempt) {
                HotelMap(
                    hotel = hotel,
                    colors = state.cityPalette[state.startCity],
                    others = if (fromList) state.hotels.items.filter { it.id != hotel.id } else emptyList(),
                    onClick = model::viewHotel,
                    onLoad = { mapFailed = !it },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

/** Карта открывается над [hotel]; нажатие на метку из [others] сообщает этот отель и карту не двигает. */
@Composable
private fun HotelMap(
    hotel: Hotel,
    colors: CityColors,
    others: List<Hotel>,
    onClick: (Hotel) -> Unit,
    onLoad: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mark = rememberHotelMark(colors)
    val current = remember(hotel) { pointsGeoJson(listOf(hotel.id to GeoPoint(hotel.lat, hotel.lon))) }
    val near = remember(others) { others.map { MapMarker(it.id, it.lat, it.lon, kind = MarkerKind.HotelOption) } }
    val currentOthers = rememberUpdatedState(others)
    val state = rememberMapState(
        baseStyle = BaseStyle.Uri(LocalMapStyle.current.url),
        initialCameraPosition = CameraPosition(
            center = Position(longitude = hotel.lon, latitude = hotel.lat),
            zoom = POINT_ZOOM,
        ),
    ) {
        // Цвета соседних отелей не зависят от города.
        MarkerLayers(
            near,
            colors.sign,
            idPrefix = "near",
            onClick = { features ->
                val id = (features.firstOrNull()?.properties?.get("id") as? JsonPrimitive)?.content
                val tapped = currentOthers.value.find { it.id == id }
                if (tapped != null) {
                    onClick(tapped)
                    ClickResult.Consume
                } else {
                    ClickResult.Pass
                }
            },
        )
        SymbolLayer(
            id = "hotel",
            source = rememberGeoJsonSource(GeoJsonData.JsonString(current)),
            iconImage = image(mark, DpSize(HOTEL_MARK, HOTEL_MARK)),
            iconAllowOverlap = const(true),
            iconIgnorePlacement = const(true),
        )
    }
    MapLoadEffect(state, onLoad)
    MaplibreMap(modifier = modifier, state = state) { MapControls() }
}
