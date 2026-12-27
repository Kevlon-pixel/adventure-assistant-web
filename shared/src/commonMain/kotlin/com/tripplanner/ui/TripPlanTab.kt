package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Hotel
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.RouteLeg
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.TripStart
import com.tripplanner.res.Res
import com.tripplanner.res.day_number
import com.tripplanner.res.duration_title
import com.tripplanner.res.item_actions
import com.tripplanner.res.item_move_day
import com.tripplanner.res.item_remove
import com.tripplanner.res.item_swap
import com.tripplanner.res.item_time
import com.tripplanner.res.map_open_in
import com.tripplanner.res.plan_add_short
import com.tripplanner.res.plan_return
import com.tripplanner.res.plan_return_hint
import com.tripplanner.res.plan_tab_add
import com.tripplanner.res.plan_tab_empty
import com.tripplanner.res.plan_tab_empty_hint
import com.tripplanner.res.plan_tab_move_title
import com.tripplanner.res.plan_tab_read_failed
import com.tripplanner.res.plan_tab_reopen
import com.tripplanner.res.plan_total
import com.tripplanner.res.plan_travel
import com.tripplanner.res.plan_travel_approximate
import com.tripplanner.res.road
import com.tripplanner.res.road_approximate
import com.tripplanner.res.time_reset
import com.tripplanner.res.trip_day_city
import com.tripplanner.res.trip_start_hotel
import com.tripplanner.res.trip_start_point
import com.tripplanner.res.way_car
import com.tripplanner.res.way_foot
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.CityDays
import com.tripplanner.ui.kit.IconButtonKind
import com.tripplanner.ui.kit.LARGE_TEXT
import com.tripplanner.ui.kit.LimitedFontScale
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.NumberDisc
import com.tripplanner.ui.kit.PinnedBar
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteSheet
import com.tripplanner.ui.kit.RouteSpinner
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTimeDialog
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.isHugeText
import com.tripplanner.ui.kit.withHardSpaces
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.serialization.json.add
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.expressions.dsl.const

/**
 * План выбранного дня одной линией: точка старта, места по порядку и дорога между ними. Цветная часть линии
 * у места тем длиннее, чем дольше в нём находиться.
 *
 * @param cities дни поездки по городам: цвета линии и списка дней
 */
@Composable
internal fun PlanTab(state: TripState, cities: List<CityDays>, model: TripViewModel, onOpenPlace: (String) -> Unit) {
    // Хранятся id пунктов: так открытое окно переживает поворот экрана.
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var timeFor by rememberSaveable { mutableStateOf<String?>(null) }
    var durationFor by rememberSaveable { mutableStateOf<String?>(null) }
    var dayFor by rememberSaveable { mutableStateOf<String?>(null) }
    var mapFor by rememberSaveable { mutableStateOf<String?>(null) }
    val items = state.dayItems
    fun planned(id: String?): PlannedItem? = items?.find { it.item.id == id }
    val start = state.dayStart
    val route = state.route
    val colors = cities.last { it.firstDay <= state.day }.colors
    val grid = planGrid()

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        // Строка есть и тогда, когда показать нечего: список держится за первый видимый элемент, и
        // появившееся над ним предупреждение осталось бы за верхним краем.
        item(key = "route-summary") {
            Column(Modifier.heightIn(min = 8.dp)) { DayNotices(route, state.dayOverview, onRetry = model::retryRoute) }
        }
        if (items == null) {
            item(key = "loading") {
                SkeletonOrProblem(
                    problem = Problem(
                        stringResource(Res.string.plan_tab_read_failed),
                        stringResource(Res.string.plan_tab_reopen),
                    ),
                ) { PlannedItemsSkeleton() }
            }
        } else if (items.isEmpty()) {
            // Синхронизация записывает поездку вместе с пунктами: ждать их отдельно незачем.
            item(key = "empty") { EmptyDay() }
        }
        val shown = items.orEmpty()
        val legs = legsBetween(shown, route)
        val way = (route.shown?.profile ?: state.profile).way
        if (start != null) {
            item(key = "start") {
                val firstRoad: (@Composable () -> Unit)? = if (shown.isEmpty()) {
                    null
                } else {
                    // Со стартом первый отрезок маршрута ведёт от него к первому пункту.
                    { RoadText(grid, legs?.firstOrNull()?.let { travelText(it, way, approximate = false) }) }
                }
                PointRow(
                    grid = grid,
                    start = start,
                    colors = colors,
                    time = state.leaveTime,
                    title = start.name?.takeIf { it.isNotBlank() } ?: start.label,
                    hint = null,
                    road = firstRoad,
                )
            }
        }
        shown.forEachIndexed { index, planned ->
            if (index > 0) {
                // Между соседними пунктами — дорога от одного к другому и перестановка этой пары.
                item(key = "link-${planned.item.id}") {
                    val leg = legs?.getOrNull(if (start != null) index else index - 1)
                    RoadRow(
                        grid = grid,
                        color = colors.line,
                        travel = leg?.let { travelText(it, way, approximate = false) },
                        swapping = state.swapping == planned.item.id,
                        onSwap = { model.swapItems(shown[index - 1].item.id, planned.item.id) },
                    )
                }
            }
            item(key = planned.item.id) {
                PlaceRow(
                    grid = grid,
                    number = index + 1,
                    planned = planned,
                    colors = colors,
                    onClick = planned.place?.let { place -> { onOpenPlace(place.id) } },
                    onDuration = { durationFor = planned.item.id },
                    moving = planned.item.id in state.movingToDay,
                    onMenu = { menuFor = planned.item.id },
                )
            }
        }
        if (start != null && shown.isNotEmpty()) {
            // Возврат виден всегда; пока путь неизвестен — без времени.
            item(key = "return-link") {
                val approximate = route.shown?.approximate == true
                RoadRow(grid, colors.line, state.returnLeg?.let { travelText(it, way, approximate) }, onSwap = null)
            }
            item(key = "return") {
                val name = start.name?.takeIf { it.isNotBlank() } ?: start.label
                val time = state.returnTime
                PointRow(
                    grid = grid,
                    start = start,
                    colors = colors,
                    time = time,
                    title = stringResource(Res.string.plan_return),
                    hint = if (time == null) name else stringResource(Res.string.plan_return_hint, name),
                )
            }
        }
    }

    planned(menuFor)?.let { planned ->
        ItemMenu(
            planned = planned,
            canChangeDay = state.days.size > 1,
            onDismiss = { menuFor = null },
            onTime = { timeFor = planned.item.id },
            onDuration = { durationFor = planned.item.id },
            onDay = { dayFor = planned.item.id },
            // Пункт без координат в картах открыть нечем.
            onOpenInMaps = planned.point()?.let { { mapFor = planned.item.id } },
            onRemove = { model.removeItem(planned.item.id) },
        )
    }
    planned(mapFor)?.point()?.let { point -> ExternalMapsDialog(point, onDismiss = { mapFor = null }) }
    planned(timeFor)?.let { planned ->
        val initial = planned.item.startTime
        fun change(time: LocalTime?) {
            model.setItemTime(planned, time)
            timeFor = null
        }
        RouteTimeDialog(
            title = stringResource(Res.string.item_time),
            initial = initial ?: DEFAULT_START,
            onDismiss = { timeFor = null },
            onConfirm = ::change,
            reset = initial?.let { stringResource(Res.string.time_reset) to { change(null) } },
        )
    }
    planned(durationFor)?.let { planned ->
        DurationDialog(
            minutes = planned.item.durationMin,
            askShift = state.canShiftAfter(planned),
            onConfirm = { minutes, shift ->
                model.setItemDuration(planned.item.id, minutes, shift)
                durationFor = null
            },
            onDismiss = { durationFor = null },
        )
    }
    planned(dayFor)?.let { planned ->
        RouteSheet(stringResource(Res.string.plan_tab_move_title), onDismiss = { dayFor = null }) {
            for (city in cities) {
                city.days.forEachIndexed { i, date ->
                    val day = city.firstDay + i
                    if (day != planned.item.dayIndex) {
                        val name = date.weekdayDayMonth()
                        RouteRow(
                            title = stringResource(Res.string.day_number, day + 1),
                            subtitle = city.city?.let { stringResource(Res.string.trip_day_city, name, it) } ?: name,
                            leading = { NumberDisc(date.day, city.colors) },
                            divider = day != state.days.lastIndex,
                            onClick = {
                                model.moveItemToDay(planned.item.id, day)
                                dayFor = null
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Действия с местом. Пункт «Перенести» есть, только если в поездке больше одного дня. */
@Composable
private fun ItemMenu(
    planned: PlannedItem,
    canChangeDay: Boolean,
    onDismiss: () -> Unit,
    onTime: () -> Unit,
    onDuration: () -> Unit,
    onDay: () -> Unit,
    onOpenInMaps: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    RouteSheet(planned.title ?: stringResource(Res.string.item_actions), onDismiss) {
        @Composable
        fun action(label: String, icon: ImageVector, danger: Boolean = false, onPick: () -> Unit) =
            RouteRow(label, icon = icon, danger = danger, divider = !danger, onClick = {
                onDismiss()
                onPick()
            })
        action(stringResource(Res.string.item_time), RouteIcons.Clock, onPick = onTime)
        action(stringResource(Res.string.duration_title), RouteIcons.Hourglass, onPick = onDuration)
        if (canChangeDay) action(stringResource(Res.string.item_move_day), RouteIcons.Calendar, onPick = onDay)
        onOpenInMaps?.let { action(stringResource(Res.string.map_open_in), RouteIcons.Map, onPick = it) }
        action(stringResource(Res.string.item_remove), RouteIcons.Delete, danger = true, onPick = onRemove)
    }
}

/** Что с днём не так: маршрут не построен, места слишком далеко, день слишком длинный. */
@Composable
private fun DayNotices(route: RouteState, overview: DayOverview, onRetry: () -> Unit) {
    val place = Modifier.padding(start = ScreenPadding, top = 8.dp, end = ScreenPadding, bottom = 8.dp)
    if (route is RouteState.Failed) RouteFailure(route.reason, onRetry, place)
    overview.tooFar?.let { TooFarNotice(it, place) }
    overview.total?.let { DayLoadNotice(it.load, it.totalMinutes, place) }
    overview.atLeast?.let { DayLoadNotice(it.load, it.totalMinutes, place, atLeast = true) }
}

@Composable
internal fun EmptyDay() {
    Column(
        Modifier.fillMaxWidth().padding(start = ScreenPadding, top = 16.dp, end = ScreenPadding, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RouteTitle(stringResource(Res.string.plan_tab_empty), style = RouteText.t3)
        Text(stringResource(Res.string.plan_tab_empty_hint).withHardSpaces(), style = RouteText.t4)
    }
}

/**
 * Полоса внизу плана: всё время дня вместе с посещениями, дорога и кнопка «Добавить место». Пока о дне
 * сказать нечего, кнопка занимает всю ширину.
 */
@Composable
internal fun PlanBar(state: TripState, onAdd: () -> Unit) {
    val total = state.dayOverview.total
    val road = state.route.shown
    val loading = state.route == RouteState.Loading
    if (total == null && road == null && !loading) {
        PinnedActionBar(stringResource(Res.string.plan_tab_add), onAdd)
        return
    }
    PinnedBar {
        BoxWithConstraints {
            val iconOnly = maxWidth + ScreenPadding * 2 < 340.dp || LocalDensity.current.fontScale >= LARGE_TEXT
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    total?.let {
                        val text = stringResource(Res.string.plan_total, formatDuration(it.totalMinutes))
                        Text(text.withHardSpaces(), style = RouteText.t4Bold)
                    }
                    if (road != null) {
                        val way = stringResource(road.profile.title)
                        val text = "$way ${roadText(road.distanceM, road.durationS, road.approximate)}"
                        Text(text.withHardSpaces(), style = RouteText.t5, color = LocalRouteColors.current.mut)
                    } else if (loading) {
                        // Маршрут считается — на месте строки с итогом переливается заготовка.
                        Skeleton { Bone(Modifier.width(180.dp).height(18.dp)) }
                    }
                }
                val add = stringResource(Res.string.plan_tab_add)
                if (iconOnly) {
                    RouteIconButton(RouteIcons.Plus, add, onAdd, kind = IconButtonKind.Main)
                } else {
                    RouteButton(
                        text = stringResource(Res.string.plan_add_short),
                        onClick = onAdd,
                        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = add },
                        icon = RouteIcons.Plus,
                    )
                }
            }
        }
    }
}

/** Дорога за день: «8,9 км, 1 ч 58 мин». Без маршрутизатора сервер соединяет точки отрезками. */
@Composable
internal fun roadText(distanceM: Double, durationS: Double, approximate: Boolean): String = stringResource(
    if (approximate) Res.string.road_approximate else Res.string.road,
    formatDistance(distanceM),
    formatDurationSeconds(durationS),
)

/** Дорога до следующего места: «28 мин пешком, 2,1 км». */
@Composable
private fun travelText(leg: RouteLeg, way: StringResource, approximate: Boolean): String = stringResource(
    if (approximate) Res.string.plan_travel_approximate else Res.string.plan_travel,
    formatDurationSeconds(leg.durationS),
    stringResource(way),
    formatDistance(leg.distanceM),
)

/**
 * Отрезки маршрута дня по порядку, вместе с дорогой от точки старта и обратно к ней, если она
 * задана; null — точного времени нет.
 *
 * Отрезки маршрута идут между точками с координатами: сопоставить их с пунктами по номеру можно,
 * только если координаты есть у каждого пункта. В приближённом маршруте время посчитано
 * по прямой — за настоящее его выдавать нельзя.
 */
internal fun legsBetween(items: List<PlannedItem>, route: RouteState): List<RouteLeg>? =
    (route as? RouteState.Ready)?.route
        ?.takeIf { !it.approximate && items.all { item -> item.point() != null } }
        ?.legs

/** Способ передвижения внутри фразы о дороге: «45 мин пешком». */
internal val TravelProfile.way: StringResource
    get() = when (this) {
        TravelProfile.Foot -> Res.string.way_foot
        TravelProfile.Car -> Res.string.way_car
    }

private val TripStart.label: String
    @Composable get() =
        stringResource(if (kind == START_HOTEL) Res.string.trip_start_hotel else Res.string.trip_start_point)

/** Как сервер называет точку старта, если это отель. */
private const val START_HOTEL = "hotel"

/** Время, с которого окно выбора открывается у пункта без времени. */
private val DEFAULT_START = LocalTime(10, 0)

// --- Линия дня: время, станции и дорога между ними. ---

/** Поле слева от времени и просветы по обе стороны линии. */
private val LINE_START = 12.dp
private val TIME_GAP = 8.dp
private val TITLE_GAP = 10.dp

/** Ширина станции и цветной части линии. */
private val STATION = 32.dp
private val ACTION = 44.dp

/** Меню этой строки и перестановка в следующей не перекрываются, только если строка не ниже. */
private val PLACE_MIN_HEIGHT = 48.dp

/**
 * Раскладка строк плана: у всех строк дня линия и первая строка текста стоят на одних и тех же осях.
 *
 * @property timeWidth ширина колонки времени; null — шрифт крупный, и время стоит над названием
 * @property axis от верха строки до середины станции, времени и первой строки названия
 */
private data class PlanGrid(val timeWidth: Dp?, val axis: Dp, val timeTop: Dp, val titleTop: Dp) {
    /** С крупным шрифтом станция стоит ниже верха строки, и дорога сверху доходит до неё. */
    val stationTop: Dp get() = axis - STATION / 2
    val lineCenter: Dp get() = LINE_START + (timeWidth?.plus(TIME_GAP) ?: 0.dp) + STATION / 2
}

@Composable
private fun planGrid(): PlanGrid = with(LocalDensity.current) {
    val time = RouteText.time.lineHeight.toDp()
    val title = RouteText.t3.lineHeight.toDp()
    val axis = maxOf(STATION, time, title) / 2
    val width = if (isHugeText) null else timeColumnWidth(if (fontScale >= LARGE_TEXT) 66.dp else 56.dp)
    PlanGrid(width, axis, timeTop = axis - time / 2, titleTop = axis - title / 2)
}

/** Ширина колонки времени: [min], но время помещается целиком при любом шрифте. */
@Composable
internal fun timeColumnWidth(min: Dp): Dp {
    val style = RouteText.time
    val measurer = rememberTextMeasurer()
    val text = remember(measurer, style) { measurer.measure("00:00", style, softWrap = false).size.width }
    return maxOf(min, with(LocalDensity.current) { text.toDp() })
}

/** Высота цветной части линии: она и показывает, сколько времени занимает место. */
internal fun stayHeight(minutes: Int?): Dp = STATION + 0.3.dp * (minutes ?: 0)

/**
 * Строка плана. Колонки: время, станция, содержимое, кнопка.
 *
 * @param line что нарисовать на линии; получает её середину по горизонтали
 */
@Composable
private fun PlanRow(
    grid: PlanGrid,
    time: LocalTime?,
    modifier: Modifier,
    minHeight: Dp,
    line: DrawScope.(x: Float) -> Unit,
    station: @Composable () -> Unit,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .drawBehind { line(grid.lineCenter.toPx()) }
            .padding(start = LINE_START, end = 4.dp),
    ) {
        if (grid.timeWidth != null) {
            Box(Modifier.width(grid.timeWidth).padding(top = grid.timeTop), contentAlignment = Alignment.TopEnd) {
                TimeText(time)
            }
            Spacer(Modifier.width(TIME_GAP))
        }
        Box(Modifier.size(STATION, grid.axis * 2), contentAlignment = Alignment.Center) { station() }
        Spacer(Modifier.width(TITLE_GAP))
        val timeAbove = grid.timeWidth == null && time != null
        Column(Modifier.weight(1f).padding(top = if (timeAbove) grid.timeTop else grid.titleTop)) {
            if (timeAbove) TimeText(time)
            content()
        }
        Box(Modifier.width(ACTION)) { action() }
    }
}

@Composable
private fun TimeText(time: LocalTime?) {
    if (time != null) Text(formatTime(time), style = RouteText.time, maxLines = 1, softWrap = false)
}

/**
 * Точка старта и возвращение к ней: квадрат со значком.
 *
 * @param road дорога под точкой. Она в одной строке со стартом: название в несколько строк отодвигает её вниз,
 * а точки должны идти от самой станции
 */
@Composable
private fun PointRow(
    grid: PlanGrid,
    start: TripStart,
    colors: CityColors,
    time: LocalTime?,
    title: String,
    hint: String?,
    road: (@Composable () -> Unit)? = null,
) {
    val bg = LocalRouteColors.current.bg
    Column(
        Modifier.fillMaxWidth().drawBehind {
            if (road != null) {
                val from = grid.axis + STATION / 2
                roadDots(grid.lineCenter.toPx(), from.toPx(), size.height + grid.stationTop.toPx(), colors.line)
            }
        },
    ) {
        PlanRow(
            grid = grid,
            time = time,
            modifier = Modifier,
            minHeight = STATION,
            line = {},
            station = {
                Box(
                    Modifier.size(STATION).background(bg, StationShape).border(4.dp, colors.line, StationShape),
                    contentAlignment = Alignment.Center,
                ) {
                    val icon = if (start.kind == START_HOTEL) RouteIcons.Hotel else RouteIcons.Pin
                    RouteIcon(icon, start.label, size = 16.dp)
                }
            },
        ) {
            RouteTitle(title, style = RouteText.t3)
            hint?.let { Hint(it) }
        }
        road?.invoke()
    }
}

private val StationShape = RoundedCornerShape(10.dp)

/**
 * Место дня: время, номер на линии, название и длительность.
 * Нажатие открывает карточку места, нажатие на длительность — её выбор; остальные действия — в меню.
 *
 * @param moving место переносится в другой день: на месте меню — ожидание
 */
@Composable
private fun PlaceRow(
    grid: PlanGrid,
    number: Int,
    planned: PlannedItem,
    colors: CityColors,
    onClick: (() -> Unit)?,
    onDuration: () -> Unit,
    moving: Boolean,
    onMenu: () -> Unit,
) {
    val neutral = LocalRouteColors.current.line
    val stay = stayHeight(planned.item.durationMin)
    val top = grid.stationTop
    PlanRow(
        grid = grid,
        time = planned.item.startTime,
        modifier = if (onClick == null) Modifier else Modifier.clickable(onClick = onClick),
        minHeight = maxOf(top + stay, PLACE_MIN_HEIGHT),
        line = { x ->
            val radius = STATION.toPx() / 2
            val colored = top.toPx() + stay.toPx()
            val thin = 6.dp.toPx()
            // Остаток короче своей ширины выглядел бы соринкой.
            if (size.height - colored > thin) {
                drawRect(neutral, Offset(x - thin / 2, colored - radius), Size(thin, size.height - colored + radius))
            }
            drawRoundRect(
                colors.line, Offset(x - radius, top.toPx()), Size(radius * 2, stay.toPx()), CornerRadius(radius),
            )
            drawCircle(colors.onLine, 12.dp.toPx(), Offset(x, grid.axis.toPx()))
        },
        station = {
            LimitedFontScale {
                Text("$number", style = RouteText.t4Bold.copy(fontWeight = FontWeight.Black), color = colors.line)
            }
        },
        action = {
            val place = Modifier.offset(y = grid.axis - ACTION / 2)
            if (moving) {
                Box(place.size(ACTION), contentAlignment = Alignment.Center) { RouteSpinner(size = 24.dp) }
            } else {
                RouteIconButton(RouteIcons.More, stringResource(Res.string.item_actions), onMenu, place)
            }
        },
    ) {
        planned.title?.let { RouteTitle(it, style = RouteText.t3) }
        planned.item.durationMin?.let { minutes ->
            Row(
                modifier = Modifier
                    .touchBelow()
                    .clickable(
                        onClickLabel = stringResource(Res.string.duration_title),
                        role = Role.Button,
                        onClick = onDuration,
                    )
                    .padding(top = TOUCH_ABOVE, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val height = with(LocalDensity.current) { RouteText.t5Bold.lineHeight.toDp() }
                Box(Modifier.height(height), contentAlignment = Alignment.Center) {
                    RouteIcon(RouteIcons.Clock, null, size = 16.dp)
                }
                Text(
                    formatDuration(minutes).withHardSpaces(),
                    style = RouteText.t5Bold,
                    textDecoration = TextDecoration.Underline,
                )
            }
        }
    }
}

/** На сколько область нажатия длительности заходит на название. */
private val TOUCH_ABOVE = 6.dp

/** Область нажатия не ниже 44, а в строке занимает только высоту текста: остаток заходит на дорогу под местом. */
private fun Modifier.touchBelow(): Modifier = layout { measurable, constraints ->
    val above = TOUCH_ABOVE.roundToPx()
    val min = ACTION.roundToPx()
    val text = measurable.minIntrinsicHeight(constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(minWidth = min, minHeight = min))
    layout(placeable.width, text - above) { placeable.place(0, -above) }
}

/**
 * Дорога между соседними пунктами и кнопка, меняющая эти два пункта местами. Так порядок правится одним
 * нажатием, а у самих мест нет лишних кнопок.
 *
 * @param travel время в пути между пунктами; null — маршрут не построен или построен приближённо
 * @param swapping пара уже меняется: на месте значка — ожидание
 * @param onSwap null — менять местами нечего: на одном из концов точка старта
 */
@Composable
private fun RoadRow(grid: PlanGrid, color: Color, travel: String?, swapping: Boolean = false, onSwap: (() -> Unit)?) {
    Box(
        Modifier.drawBehind { roadDots(grid.lineCenter.toPx(), 0f, size.height + grid.stationTop.toPx(), color) },
    ) {
        RoadText(grid, travel)
        if (onSwap != null) {
            Box(Modifier.matchParentSize().padding(end = 4.dp), contentAlignment = Alignment.CenterEnd) {
                if (swapping) {
                    RouteSpinner(Modifier.padding(end = 10.dp), size = 24.dp)
                } else {
                    RouteIcon(RouteIcons.Swap, null, Modifier.padding(end = 10.dp), size = 24.dp)
                }
                val swapLabel = stringResource(Res.string.item_swap)
                // Область нажатия приподнята: снизу к ней подходит меню следующего места.
                val lift = (ACTION / 2 - grid.axis).coerceAtLeast(0.dp)
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .wrapContentHeight(Alignment.Bottom, unbounded = true)
                        .offset(y = -lift)
                        .size(ACTION)
                        .clip(RouteShapes.Control)
                        .clickable(role = Role.Button, onClick = onSwap)
                        .semantics { contentDescription = swapLabel },
                )
            }
        }
    }
}

/** Сколько идти или ехать; без [travel] от строки остаётся только высота. */
@Composable
private fun RoadText(grid: PlanGrid, travel: String?) {
    Box(Modifier.fillMaxWidth().heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
        if (travel != null) {
            Text(
                travel.withHardSpaces(),
                style = RouteText.t5,
                color = LocalRouteColors.current.mut,
                modifier = Modifier
                    .padding(
                        start = grid.lineCenter + STATION / 2 + TITLE_GAP, top = 4.dp, end = ACTION + 4.dp, bottom = 4.dp,
                    )
                    .readBelow(),
            )
        }
    }
}

/** На сколько рамка чтения дороги ниже самого текста. */
private val READ_BELOW = 8.dp

/**
 * Опускает верх рамки чтения, не сдвигая текст: сверху на него заходит область нажатия длительности ([touchBelow]),
 * и система доступности обрезала бы её по этой рамке.
 */
private fun Modifier.readBelow(): Modifier = this
    .padding(top = READ_BELOW)
    .semantics {}
    .layout { measurable, constraints ->
        val cut = READ_BELOW.roundToPx()
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height - cut) { placeable.place(0, -cut) }
    }

private val ROAD_STEP = 12.dp

/** Точки дороги от [from] до [to]: шаг подгоняется под целое число, от станций одинаковый просвет. */
private fun DrawScope.roadDots(x: Float, from: Float, to: Float, color: Color) {
    val radius = 3.dp.toPx()
    val first = from + 3.dp.toPx() + radius
    val length = to - 3.dp.toPx() - radius - first
    val steps = (length / ROAD_STEP.toPx()).roundToInt().coerceAtLeast(1)
    for (i in 0..steps) drawCircle(color, radius, Offset(x, first + length * i / steps))
}
