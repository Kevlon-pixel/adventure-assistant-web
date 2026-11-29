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
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.PlannedItem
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
import com.tripplanner.res.plan_tab_route
import com.tripplanner.res.plan_tab_travel
import com.tripplanner.res.time_reset
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

/** План выбранного дня: пункты по порядку, дорога между ними, действия над пунктом. */
@Composable
internal fun PlanTab(state: TripState, model: TripViewModel, onOpenPlace: (String) -> Unit) {
    var timeFor by remember { mutableStateOf<PlannedItem?>(null) }
    var dayFor by remember { mutableStateOf<PlannedItem?>(null) }
    var mapFor by remember { mutableStateOf<GeoPoint?>(null) }
    val items = state.dayItems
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
                        Res.string.plan_tab_route,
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
            is RouteState.Failed, RouteState.None -> Unit
        }
        if (items.isNullOrEmpty()) {
            // Пункты ещё читаются из базы либо на этот день ничего не запланировано.
            item(key = "empty") {
                SkeletonOrProblem(
                    problem = if (items == null) {
                        Problem(
                            stringResource(Res.string.plan_tab_read_failed),
                            stringResource(Res.string.plan_tab_reopen),
                        )
                    } else {
                        Problem(
                            stringResource(Res.string.plan_tab_empty),
                            stringResource(Res.string.plan_tab_empty_hint),
                        )
                    },
                ) { PlannedItemsSkeleton() }
            }
        }
        val shown = items.orEmpty()
        // Отрезки маршрута идут между точками с координатами. Сопоставить их с пунктами по номеру
        // можно, только если координаты есть у каждого пункта дня.
        val legs = (route as? RouteState.Ready)?.route?.legs?.takeIf { shown.all { it.lat != null } }
        shown.forEachIndexed { index, planned ->
            if (index > 0) {
                // Между соседними пунктами — дорога от одного к другому и перестановка этой пары.
                item(key = "link-${planned.item.id}") {
                    val leg = legs?.getOrNull(index - 1)
                    ItemLink(
                        travel = leg?.let {
                            stringResource(Res.string.plan_tab_travel, formatDurationSeconds(it.durationS))
                        },
                        onSwap = { model.moveItem(planned.item.id, -1) },
                    )
                }
            }
            item(key = planned.item.id) {
                PlannedItemCard(
                    number = index + 1,
                    planned = planned,
                    canChangeDay = state.days.size > 1,
                    onClick = { planned.place?.let { onOpenPlace(it.id) } },
                    onTime = { timeFor = planned },
                    onDay = { dayFor = planned },
                    // Пункт без координат в картах открыть нечем.
                    onOpenInMaps = planned.point()?.let { point -> { mapFor = point } },
                    onRemove = { model.removeItem(planned.item.id) },
                )
            }
        }
    }

    mapFor?.let { point -> ExternalMapsDialog(point, onDismiss = { mapFor = null }) }
    timeFor?.let { planned ->
        TimeDialog(
            initial = planned.item.startTime,
            onDismiss = { timeFor = null },
            onConfirm = { time ->
                model.setItemTime(planned, time)
                timeFor = null
            },
        )
    }
    dayFor?.let { planned ->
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
                                supportingContent = { Text(date.weekdayDayMonth()) },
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
 * @param travel время в пути между пунктами; null — маршрут не построен
 */
@Composable
private fun ItemLink(travel: String?, onSwap: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(40.dp).padding(start = 39.dp),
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
        text = { TimePicker(picker) },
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

/** Час, с которого окно выбора времени открывается у пункта без времени. */
private const val DEFAULT_START_HOUR = 10
