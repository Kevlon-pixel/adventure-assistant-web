package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.model.AreaStatus
import com.tripplanner.model.Destination
import com.tripplanner.model.Hotel
import com.tripplanner.res.Res
import com.tripplanner.res.action_retry
import com.tripplanner.res.hotel_kind_apartment
import com.tripplanner.res.hotel_kind_guest_house
import com.tripplanner.res.hotel_kind_hostel
import com.tripplanner.res.hotel_kind_hotel
import com.tripplanner.res.hotel_kind_motel
import com.tripplanner.res.hotel_on_map
import com.tripplanner.res.hotel_on_map_label
import com.tripplanner.res.hotel_stars
import com.tripplanner.res.hotels_failed
import com.tripplanner.res.hotels_nothing
import com.tripplanner.res.hotels_nothing_hint
import com.tripplanner.res.hotels_search
import com.tripplanner.res.hotels_slow
import com.tripplanner.res.hotels_source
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
import com.tripplanner.res.start_undecided
import com.tripplanner.res.start_undecided_hint
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.NumberDisc
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteField
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteOption
import com.tripplanner.ui.kit.RouteSearch
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.bottomLine
import com.tripplanner.ui.kit.isHugeText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Масштаб, при котором видны отдельные улицы: точку старта ищут с точностью до дома. */
internal const val POINT_ZOOM = 14.0

/** Сколько строк до конца списка остаётся, когда подгружается следующая часть. */
private const val LOAD_AHEAD = 10

/** Шаг «Откуда начинаем?»: по вопросу на каждый город. */
@Composable
internal fun StartStep(state: TripWizardState, model: TripWizardViewModel) {
    val city = state.asked ?: return
    // Место в списке отелей переживает просмотр карты; новый поиск начинается сверху.
    val hotels = rememberSaveable(state.startMode, city.key, state.hotelQuery, saver = LazyListState.Saver) { LazyListState() }
    val viewed = state.viewedHotel
    when {
        viewed != null -> HotelOnMap(state, viewed, model)
        state.startMode == StartMode.Hotel -> HotelPicker(state, hotels, model)
        state.startMode == StartMode.Point -> StartPointPicker(state, city, model)
        else -> StartOptions(state, city, model)
    }
}

@Composable
private fun StartOptions(state: TripWizardState, city: Destination, model: TripWizardViewModel) {
    val start = state.starts[city.key]
    WizardPage(state, stringResource(Res.string.start_title), model) { modifier ->
        // У каждого города своя прокрутка.
        key(city.key) {
            WizardOptions(modifier.selectableGroup()) {
                Row(
                    Modifier.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (state.cities.size > 1) NumberDisc(state.startCity + 1, state.cityPalette[state.startCity])
                    CityText(city)
                }
                HotelChoice(state.areas[city.key] ?: AreaLoad(), state.chosenHotel?.name, city, model)
                val point = start?.takeIf { it.kind == TripWizardViewModel.POINT }
                RouteOption(
                    title = stringResource(Res.string.start_point),
                    selected = point != null,
                    onClick = model::pickPoint,
                    hint = if (point == null) stringResource(Res.string.start_point_hint) else state.startName(city),
                    icon = RouteIcons.Pin,
                    // Адрес выбранной точки приходит позже самой точки.
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                RouteOption(
                    title = stringResource(Res.string.start_undecided),
                    selected = city.key in state.undecided,
                    onClick = model::startUndecided,
                    hint = stringResource(Res.string.start_undecided_hint),
                    icon = RouteIcons.Help,
                )
                state.addressSource(city)?.let { SourceNote(it) }
            }
        }
    }
}

/** Отель: доступен, когда сервер загрузил список; пока его нет, видно почему. */
@Composable
private fun HotelChoice(load: AreaLoad, chosen: String?, city: Destination, model: TripWizardViewModel) {
    val hotels = load.area?.takeIf { it.status == AreaStatus.Ready }?.hotelsCount
    val failed = !load.ready && !load.running
    Column {
        RouteOption(
            title = stringResource(Res.string.start_hotel),
            selected = chosen != null,
            onClick = model::pickHotel,
            hint = when {
                chosen != null -> chosen
                hotels == 0 -> stringResource(Res.string.start_hotel_none)
                hotels != null -> stringResource(Res.string.start_hotel_count, hotels)
                load.error != null -> load.error.resolve()
                failed -> stringResource(Res.string.start_hotel_failed)
                else -> stringResource(Res.string.start_hotel_loading)
            },
            icon = if (load.running) RouteIcons.Hourglass else RouteIcons.Hotel,
            enabled = hotels != null && hotels > 0,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        when {
            chosen != null -> OnMapLink(chosen, model::viewChosenHotel)
            failed -> RouteTextButton(stringResource(Res.string.action_retry), { model.retryAreas(city) })
        }
    }
}

@Composable
private fun HotelPicker(state: TripWizardState, list: LazyListState, model: TripWizardViewModel) {
    val hotels = state.hotels
    WizardPage(
        state,
        stringResource(Res.string.start_hotel_title),
        model,
        bottom = { SourceNote(stringResource(Res.string.hotels_source)) },
    ) { modifier ->
        Column(modifier) {
            RouteSearch(
                value = state.hotelQuery,
                onValueChange = model::searchHotels,
                placeholder = stringResource(Res.string.hotels_search),
                modifier = Modifier.fillMaxWidth().searchPadding(),
            )
            when {
                hotels.items.isNotEmpty() -> HotelList(state, list, model)
                hotels.error != null || hotels.loading -> SkeletonOrProblem(
                    problem = loadProblem(hotels.error, Res.string.hotels_slow, Res.string.hotels_failed, model::retryHotels),
                    resetKey = hotels.attempt,
                ) { RowsSkeleton() }
                else -> ProblemView(
                    Problem(stringResource(Res.string.hotels_nothing), stringResource(Res.string.hotels_nothing_hint)),
                )
            }
        }
    }
}

@Composable
private fun HotelList(state: TripWizardState, list: LazyListState, model: TripWizardViewModel) {
    val chosen = state.chosenHotel?.hotelId
    LaunchedEffect(list) {
        snapshotFlow { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - LOAD_AHEAD }
            .collect { nearEnd -> if (nearEnd) model.moreHotels() }
    }
    LazyColumn(Modifier.fillMaxWidth(), list, contentPadding = PaddingValues(bottom = 16.dp)) {
        items(state.hotels.items, key = { it.id }) { hotel ->
            HotelRow(hotel, selected = hotel.id == chosen, onClick = { model.startFrom(hotel) }, onMap = { model.viewHotel(hotel) })
        }
    }
}

@Composable
private fun HotelRow(hotel: Hotel, selected: Boolean, onClick: () -> Unit, onMap: () -> Unit) {
    val row = Modifier.fillMaxWidth()
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { this.selected = selected }
        .bottomLine(ScreenPadding)
        .padding(horizontal = ScreenPadding, vertical = 10.dp)

    @Composable
    fun text(modifier: Modifier) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) { HotelText(hotel) }
            if (selected) RouteIcon(RouteIcons.Check, null, size = 20.dp)
        }
    }

    @Composable
    fun map() {
        val label = stringResource(Res.string.hotel_on_map_label, hotel.name)
        RouteButton(
            stringResource(Res.string.hotel_on_map),
            onMap,
            Modifier.semantics { contentDescription = label },
            ButtonKind.Second,
            RouteIcons.Pin,
        )
    }

    // С крупным шрифтом кнопка встаёт под название.
    if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) {
        Column(row, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            text(Modifier.fillMaxWidth())
            map()
        }
    } else {
        Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            text(Modifier.weight(1f))
            map()
        }
    }
}

/** Выбранный отель на карте: ссылка под вариантом ответа. */
@Composable
private fun OnMapLink(hotel: String, onClick: () -> Unit) {
    val label = stringResource(Res.string.hotel_on_map_label, hotel)
    RouteTextButton(stringResource(Res.string.hotel_on_map), onClick, Modifier.semantics { contentDescription = label })
}

/** Название отеля и то, что о нём известно. */
@Composable
internal fun HotelText(hotel: Hotel) {
    RouteTitle(hotel.name, style = RouteText.t3)
    val kind = hotelKinds[hotel.kind]?.let { stringResource(it) }
    val stars = hotel.stars?.takeIf { it > 0 }
    if (kind != null || stars != null) {
        val spoken = listOfNotNull(kind, stars?.let { stringResource(Res.string.hotel_stars, it) }).joinToString(", ")
        Text(
            listOfNotNull(kind, stars?.let { "★".repeat(it) }).joinToString(", "),
            style = RouteText.t5,
            color = LocalRouteColors.current.mut,
            modifier = Modifier.semantics { contentDescription = spoken },
        )
    }
    hotel.address?.let { Hint(it) }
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
    val move = stringResource(Res.string.start_point_move, city.name)
    var mapFailed by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    WizardPage(
        state,
        stringResource(Res.string.start_point_title),
        model,
        details = {
            // С очень крупным шрифтом подсказка над картой не оставила бы ей места.
            if (isHugeText) Hint(move)
            // Строки занимают место и без адреса: иначе карта меняла бы высоту при каждом сдвиге.
            Text(
                state.startPointAddress?.address.orEmpty(),
                style = RouteText.t3,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
            SourceNote(state.startPointAddress?.attribution.orEmpty())
            RouteField(
                value = state.startPointName,
                onValueChange = model::nameStartPoint,
                label = stringResource(Res.string.start_point_name),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        bottom = {
            RouteButton(
                stringResource(Res.string.start_point_choose),
                model::startFromPoint,
                Modifier.fillMaxWidth(),
                enabled = !mapFailed,
            )
        },
    ) { modifier ->
        Column(modifier) {
            if (!isHugeText) {
                Box(Modifier.padding(start = ScreenPadding, end = ScreenPadding, bottom = 8.dp)) { Hint(move) }
            }
            if (mapFailed) {
                MapFailure(
                    stringResource(Res.string.start_point_map_failed),
                    onRetry = {
                        mapFailed = false
                        attempt++
                    },
                    modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp),
                )
            }
            // Карта открывается один раз: дальше точку задаёт она сама. Повтор создаёт карту заново.
            key(attempt) {
                PointPickerMap(
                    start = point,
                    zoom = POINT_ZOOM,
                    onMove = model::movePoint,
                    onLoad = { mapFailed = !it },
                    // Клавиатура на низком экране забирает у карты всю высоту: метка не должна выйти за неё.
                    modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                )
            }
        }
    }
}
