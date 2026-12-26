package com.tripplanner.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.RouteLeg
import com.tripplanner.model.TripStart
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_done
import com.tripplanner.res.day_number
import com.tripplanner.res.item_actions
import com.tripplanner.res.item_move_day
import com.tripplanner.res.item_remove
import com.tripplanner.res.item_swap
import com.tripplanner.res.item_time
import com.tripplanner.res.map_open_in
import com.tripplanner.res.plan_tab_empty
import com.tripplanner.res.plan_tab_empty_hint
import com.tripplanner.res.plan_tab_move_title
import com.tripplanner.res.plan_tab_read_failed
import com.tripplanner.res.plan_tab_reopen
import com.tripplanner.res.plan_tab_return
import com.tripplanner.res.plan_tab_route
import com.tripplanner.res.plan_tab_route_approximate
import com.tripplanner.res.plan_tab_travel
import com.tripplanner.res.time_reset
import com.tripplanner.res.trip_day_with_city
import com.tripplanner.res.trip_start_hotel
import com.tripplanner.res.trip_start_point
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

/** План выбранного дня: точка старта, пункты по порядку, дорога между ними, действия над пунктом. */
@Composable
internal fun PlanTab(state: TripState, model: TripViewModel, onOpenPlace: (String) -> Unit) {
    // Хранятся id пунктов: так открытое окно переживает поворот экрана.
    var timeFor by rememberSaveable { mutableStateOf<String?>(null) }
    var dayFor by rememberSaveable { mutableStateOf<String?>(null) }
    var mapFor by rememberSaveable { mutableStateOf<String?>(null) }
    val items = state.dayItems
    fun planned(id: String?): PlannedItem? = items?.find { it.item.id == id }
    val start = state.dayStart
    val route = state.route

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
    ) {
        when (route) {
            is RouteState.Ready -> item(key = "route-summary") {
                MetaPill(
                    icon = ClockIcon,
                    text = stringResource(
                        // Сервер остался без маршрутизатора и соединил точки отрезками.
                        if (route.route.approximate) {
                            Res.string.plan_tab_route_approximate
                        } else {
                            Res.string.plan_tab_route
                        },
                        formatDistance(route.route.distanceM),
                        formatDurationSeconds(route.route.durationS),
                    ),
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
            // Маршрут считается — на месте строки с итогом переливается заготовка.
            RouteState.Loading -> item(key = "route-summary") {
                Skeleton(Modifier.padding(bottom = 12.dp)) { Bone(Modifier.width(220.dp).height(32.dp), CircleShape) }
            }
            is RouteState.Failed -> item(key = "route-summary") {
                RouteFailure(route.reason, model::retryRoute, Modifier.padding(bottom = 4.dp))
            }
            RouteState.None -> Unit
        }
        if (start != null) item(key = "start") { StartCard(start) }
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
            item(key = "empty") {
                ProblemView(
                    Problem(stringResource(Res.string.plan_tab_empty), stringResource(Res.string.plan_tab_empty_hint)),
                )
            }
        }
        val shown = items.orEmpty()
        val legs = legsBetween(shown, route)
        shown.forEachIndexed { index, planned ->
            if (index > 0 || start != null) {
                // Между соседними пунктами — дорога от одного к другому и перестановка этой пары.
                item(key = "link-${planned.item.id}") {
                    // Со стартом первый отрезок маршрута ведёт от него к первому пункту.
                    val leg = legs?.getOrNull(if (start != null) index else index - 1)
                    ItemLink(
                        travel = leg?.let {
                            stringResource(Res.string.plan_tab_travel, formatDurationSeconds(it.durationS))
                        },
                        onSwap = if (index > 0) ({ model.moveItem(planned.item.id, -1) }) else null,
                    )
                }
            }
            item(key = planned.item.id) {
                PlannedItemCard(
                    number = index + 1,
                    planned = planned,
                    canChangeDay = state.days.size > 1,
                    onClick = { planned.place?.let { onOpenPlace(it.id) } },
                    onTime = { timeFor = planned.item.id },
                    onDay = { dayFor = planned.item.id },
                    // Пункт без координат в картах открыть нечем.
                    onOpenInMaps = planned.point()?.let { { mapFor = planned.item.id } },
                    onRemove = { model.removeItem(planned.item.id) },
                )
            }
        }
        if (start != null && shown.isNotEmpty()) {
            legs?.getOrNull(shown.size)?.let { leg ->
                item(key = "return") {
                    ItemLink(
                        travel = stringResource(Res.string.plan_tab_return, formatDurationSeconds(leg.durationS)),
                        onSwap = null,
                    )
                }
            }
        }
    }

    planned(mapFor)?.point()?.let { point -> ExternalMapsDialog(point, onDismiss = { mapFor = null }) }
    planned(timeFor)?.let { planned ->
        TimeDialog(
            initial = planned.item.startTime,
            onDismiss = { timeFor = null },
            onConfirm = { time ->
                model.setItemTime(planned, time)
                timeFor = null
            },
        )
    }
    planned(dayFor)?.let { planned ->
        AlertDialog(
            onDismissRequest = { dayFor = null },
            title = { Text(stringResource(Res.string.plan_tab_move_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.days.forEachIndexed { index, date ->
                        if (index != planned.item.dayIndex) {
                            ListItem(
                                headlineContent = { Text(stringResource(Res.string.day_number, index + 1)) },
                                colors = dialogListItemColors(),
                                supportingContent = {
                                    val city = state.dayCities.getOrNull(index)?.name
                                    val day = date.weekdayDayMonth()
                                    Text(if (city == null) day else stringResource(Res.string.trip_day_with_city, day, city))
                                },
                                modifier = Modifier.clickable {
                                    model.moveItemToDay(planned.item.id, index)
                                    dayFor = null
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { dayFor = null }) { Text(stringResource(Res.string.action_cancel)) }
            },
        )
    }
}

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

/** Точка старта дня. Без названия на его месте — то, что это за точка. */
@Composable
private fun StartCard(start: TripStart) {
    val label = stringResource(if (start.kind == START_HOTEL) Res.string.trip_start_hotel else Res.string.trip_start_point)
    val name = start.name?.takeIf { it.isNotBlank() }
    ContentCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Ширина как у фотографии места: линия дороги идёт от значка к номеру пункта.
            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    name ?: label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (name != null) Hint(label)
            }
        }
    }
}

/**
 * Пункт плана: фотография места с номером, название, время и длительность.
 * Нажатие открывает карточку места; остальные действия — в меню.
 */
@Composable
private fun PlannedItemCard(
    number: Int,
    planned: PlannedItem,
    canChangeDay: Boolean,
    onClick: () -> Unit,
    onTime: () -> Unit,
    onDay: () -> Unit,
    onOpenInMaps: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    ContentCard(Modifier.fillMaxWidth().clip(CardShape).clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ItemThumbnail(number, planned.place?.imageUrl)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                planned.title?.let {
                    Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val start = planned.item.startTime?.let(::formatTime)
                val duration = planned.item.durationMin?.let(::formatDuration)
                if (start != null || duration != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Время начала — главное в расписании, поэтому выделено цветом.
                        start?.let {
                            Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        duration?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = stringResource(Res.string.item_actions),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    @Composable
                    fun action(label: String, icon: ImageVector, danger: Boolean = false, onPick: () -> Unit) {
                        val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        DropdownMenuItem(
                            text = { Text(label, color = color) },
                            leadingIcon = { Icon(icon, contentDescription = null, tint = color) },
                            onClick = {
                                menuOpen = false
                                onPick()
                            },
                        )
                    }
                    action(stringResource(Res.string.item_time), ClockIcon, onPick = onTime)
                    if (canChangeDay) action(stringResource(Res.string.item_move_day), Icons.Default.DateRange, onPick = onDay)
                    onOpenInMaps?.let { action(stringResource(Res.string.map_open_in), MapIcon, onPick = it) }
                    action(stringResource(Res.string.item_remove), Icons.Default.Delete, danger = true, onPick = onRemove)
                }
            }
        }
    }
}

/** Фотография места с номером пункта в углу; у места без фотографии — номер на цветной подложке. */
@Composable
private fun ItemThumbnail(number: Int, imageUrl: String?) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.size(56.dp)) {
        if (imageUrl != null) {
            NetworkImage(
                url = LocalImageUrls.current.thumbnail(imageUrl),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().clip(shape),
            )
        } else {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer, shape))
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            // Белая кайма отделяет номер от фотографии любого цвета.
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.align(if (imageUrl != null) Alignment.TopStart else Alignment.Center).size(26.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text("$number", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * Связка между соседними пунктами: линия, время в пути и кнопка, меняющая эти два пункта
 * местами. Так порядок правится одним нажатием, а у самих карточек нет лишних кнопок.
 *
 * @param travel время в пути между пунктами; null — маршрут не построен или построен приближённо
 * @param onSwap null — менять местами нечего: на одном из концов точка старта
 */
@Composable
private fun ItemLink(travel: String?, onSwap: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 39.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
        Text(
            travel.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (onSwap != null) {
            IconButton(onClick = onSwap) {
                Icon(
                    SwapIcon,
                    contentDescription = stringResource(Res.string.item_swap),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** Выбор времени начала пункта. [onConfirm] с null — время сброшено. */
@Composable
private fun TimeDialog(initial: LocalTime?, onDismiss: () -> Unit, onConfirm: (LocalTime?) -> Unit) {
    val picker = rememberTimePickerState(
        initialHour = initial?.hour ?: DEFAULT_START_HOUR,
        initialMinute = initial?.minute ?: 0,
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.item_time)) },
        text = {
            val scroll = Modifier.verticalScroll(rememberScrollState())
            // На повёрнутом телефоне циферблат в окно не помещается — время вводится цифрами.
            val screenHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
            if (screenHeight < DIAL_MIN_SCREEN_HEIGHT) TimeInput(picker, scroll) else TimePicker(picker, scroll)
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime(picker.hour, picker.minute)) }) {
                Text(stringResource(Res.string.action_done))
            }
        },
        dismissButton = {
            Row {
                if (initial != null) {
                    TextButton(onClick = { onConfirm(null) }) { Text(stringResource(Res.string.time_reset)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) }
            }
        },
    )
}

/** На экране ниже этого окно с циферблатом целиком не помещается. */
private val DIAL_MIN_SCREEN_HEIGHT = 480.dp

/** Как сервер называет точку старта, если это отель. */
private const val START_HOTEL = "hotel"

/** Час, с которого окно выбора времени открывается у пункта без времени. */
private const val DEFAULT_START_HOUR = 10
