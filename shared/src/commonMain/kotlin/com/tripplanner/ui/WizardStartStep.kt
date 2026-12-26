package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.model.AreaStatus
import com.tripplanner.model.Destination
import com.tripplanner.model.Hotel
import com.tripplanner.res.Res
import com.tripplanner.res.hotel_kind_apartment
import com.tripplanner.res.hotel_kind_guest_house
import com.tripplanner.res.hotel_kind_hostel
import com.tripplanner.res.hotel_kind_hotel
import com.tripplanner.res.hotel_kind_motel
import com.tripplanner.res.hotel_stars
import com.tripplanner.res.hotels_failed
import com.tripplanner.res.hotels_nothing
import com.tripplanner.res.hotels_nothing_hint
import com.tripplanner.res.hotels_search
import com.tripplanner.res.hotels_slow
import com.tripplanner.res.hotels_source
import com.tripplanner.res.start_center
import com.tripplanner.res.start_center_hint
import com.tripplanner.res.start_center_map
import com.tripplanner.res.start_hotel
import com.tripplanner.res.start_hotel_count
import com.tripplanner.res.start_hotel_failed
import com.tripplanner.res.start_hotel_loading
import com.tripplanner.res.start_hotel_none
import com.tripplanner.res.start_hotel_title
import com.tripplanner.res.start_point
import com.tripplanner.res.start_point_choose
import com.tripplanner.res.start_point_hint
import com.tripplanner.res.start_point_map_failed
import com.tripplanner.res.start_point_move
import com.tripplanner.res.start_point_name
import com.tripplanner.res.start_point_title
import com.tripplanner.res.start_title
import com.tripplanner.ui.base.resolve
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Масштаб, при котором видны отдельные улицы: точку старта ищут с точностью до дома. */
private const val POINT_ZOOM = 14.0

/** Сколько строк до конца списка остаётся, когда подгружается следующая часть. */
private const val LOAD_AHEAD = 10

/** Шаг «Откуда начинаем?»: по вопросу на каждый город. */
@Composable
internal fun StartStep(state: TripWizardState, model: TripWizardViewModel) {
    val city = state.asked ?: return
    when (state.startMode) {
        StartMode.Options -> StartOptions(state, city, model)
        StartMode.Hotel -> HotelPicker(state, model)
        StartMode.Point -> StartPointPicker(state, city, model)
    }
}

@Composable
private fun StartOptions(state: TripWizardState, city: Destination, model: TripWizardViewModel) {
    val start = state.starts[city.key]
    val center = state.addresses[city.point]?.takeIf { it.address != null }
    WizardPage(state, stringResource(Res.string.start_title), model) { modifier ->
        // У каждого города своя прокрутка.
        key(city.key) {
            WizardOptions(modifier) {
                Row(
                    Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (state.cities.size > 1) CityNumber(state.startCity + 1)
                    CityText(city)
                }
                HotelChoice(state.areas[city.key] ?: AreaLoad(), start?.takeIf { it.kind == TripWizardViewModel.HOTEL }?.name, city, model)
                val point = start?.takeIf { it.kind == TripWizardViewModel.POINT }
                ChoiceCard(
                    icon = PinIcon,
                    title = stringResource(Res.string.start_point),
                    text = if (point == null) stringResource(Res.string.start_point_hint) else state.startName(city),
                    selected = point != null,
                    onClick = { model.pickPoint() },
                )
                ChoiceCard(
                    icon = CityIcon,
                    title = stringResource(Res.string.start_center),
                    text = stringResource(Res.string.start_center_hint),
                    selected = start == null,
                    onClick = model::startFromCenter,
                    extra = {
                        center?.address?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        TextButton(onClick = { model.pickPoint(fromCenter = true) }, contentPadding = PaddingValues(vertical = 12.dp)) {
                            Text(stringResource(Res.string.start_center_map))
                        }
                    },
                )
                (center?.attribution ?: state.addressSource(city))?.let { SourceNote(it) }
            }
        }
    }
}

/** Отель: доступен, когда сервер загрузил список; пока его нет, видно почему. */
@Composable
private fun HotelChoice(load: AreaLoad, chosen: String?, city: Destination, model: TripWizardViewModel) {
    val hotels = load.area?.takeIf { it.status == AreaStatus.Ready }?.hotelsCount
    val failed = !load.ready && !load.running
    ChoiceCard(
        icon = HotelIcon,
        title = stringResource(Res.string.start_hotel),
        text = when {
            chosen != null -> chosen
            hotels == 0 -> stringResource(Res.string.start_hotel_none)
            hotels != null -> stringResource(Res.string.start_hotel_count, hotels)
            load.error != null -> load.error.resolve()
            failed -> stringResource(Res.string.start_hotel_failed)
            else -> stringResource(Res.string.start_hotel_loading)
        },
        selected = chosen != null,
        onClick = model::pickHotel,
        enabled = hotels != null && hotels > 0,
        busy = load.running,
        extra = if (failed) {
            { WizardRetryButton { model.retryAreas(city) } }
        } else {
            null
        },
    )
}

@Composable
private fun HotelPicker(state: TripWizardState, model: TripWizardViewModel) {
    val hotels = state.hotels
    WizardPage(
        state,
        stringResource(Res.string.start_hotel_title),
        model,
        bottom = { SourceNote(stringResource(Res.string.hotels_source)) },
    ) { modifier ->
        Column(modifier) {
            SearchField(
                value = state.hotelQuery,
                onValueChange = model::searchHotels,
                placeholder = stringResource(Res.string.hotels_search),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp).heightIn(min = 52.dp),
            )
            when {
                hotels.items.isNotEmpty() -> HotelList(state, model)
                hotels.error != null || hotels.loading -> SkeletonOrProblem(
                    problem = loadProblem(hotels.error, Res.string.hotels_slow, Res.string.hotels_failed, model::retryHotels),
                    modifier = Modifier.padding(horizontal = 16.dp),
                    resetKey = hotels.attempt,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { repeat(4) { TripCardSkeleton() } }
                }
                else -> ProblemView(
                    Problem(stringResource(Res.string.hotels_nothing), stringResource(Res.string.hotels_nothing_hint)),
                )
            }
        }
    }
}

@Composable
private fun HotelList(state: TripWizardState, model: TripWizardViewModel) {
    val chosen = state.asked?.let { state.starts[it.key] }?.hotelId
    val list = rememberLazyListState()
    LaunchedEffect(list) {
        snapshotFlow { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - LOAD_AHEAD }
            .collect { nearEnd -> if (nearEnd) model.moreHotels() }
    }
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.hotels.items, key = { it.id }) { hotel ->
            HotelCard(hotel, selected = hotel.id == chosen, onClick = { model.startFrom(hotel) })
        }
    }
}

@Composable
private fun HotelCard(hotel: Hotel, selected: Boolean, onClick: () -> Unit) {
    ContentCard(Modifier.fillMaxWidth().clip(CardShape).clickable(onClick = onClick)) {
        Row(
            Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(hotel.name, style = MaterialTheme.typography.titleMedium)
                val kind = hotelKinds[hotel.kind]?.let { stringResource(it) }
                val stars = hotel.stars?.takeIf { it > 0 }
                if (kind != null || stars != null) {
                    val spoken = listOfNotNull(kind, stars?.let { stringResource(Res.string.hotel_stars, it) }).joinToString(", ")
                    Text(
                        listOfNotNull(kind, stars?.let { "★".repeat(it) }).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { contentDescription = spoken },
                    )
                }
                hotel.address?.let { Hint(it) }
            }
            if (selected) Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Виды размещения, которые приложение умеет назвать; незнакомый не показывается. */
private val hotelKinds: Map<String, StringResource> = mapOf(
    "hotel" to Res.string.hotel_kind_hotel,
    "hostel" to Res.string.hotel_kind_hostel,
    "guest_house" to Res.string.hotel_kind_guest_house,
    "apartment" to Res.string.hotel_kind_apartment,
    "motel" to Res.string.hotel_kind_motel,
)

@Composable
private fun StartPointPicker(state: TripWizardState, city: Destination, model: TripWizardViewModel) {
    val point = state.startPoint ?: return
    var mapFailed by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    WizardPage(
        state,
        stringResource(Res.string.start_point_title),
        model,
        bottom = {
            // Строки занимают место и без адреса: иначе карта меняла бы высоту при каждом сдвиге.
            Text(
                state.startPointAddress?.address.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
            SourceNote(state.startPointAddress?.attribution.orEmpty(), Modifier.padding(bottom = 8.dp))
            OutlinedTextField(
                value = state.startPointName,
                onValueChange = model::nameStartPoint,
                label = { Text(stringResource(Res.string.start_point_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = model::startFromPoint,
                enabled = !mapFailed,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp),
            ) { Text(stringResource(Res.string.start_point_choose), style = MaterialTheme.typography.titleMedium) }
        },
    ) { modifier ->
        Column(modifier) {
            Text(
                stringResource(Res.string.start_point_move, city.name),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
            if (mapFailed) {
                MapFailure(
                    stringResource(Res.string.start_point_map_failed),
                    onRetry = {
                        mapFailed = false
                        attempt++
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            // Карта открывается один раз: дальше точку задаёт она сама. Повтор создаёт карту заново.
            key(attempt) {
                PointPickerMap(
                    start = point,
                    zoom = POINT_ZOOM,
                    onMove = model::movePoint,
                    onLoad = { mapFailed = !it },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}
