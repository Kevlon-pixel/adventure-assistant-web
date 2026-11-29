package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.PlannedItem
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_done
import com.tripplanner.res.day_number
import com.tripplanner.res.item_actions
import com.tripplanner.res.item_down
import com.tripplanner.res.item_move_day
import com.tripplanner.res.item_remove
import com.tripplanner.res.item_time
import com.tripplanner.res.item_up
import com.tripplanner.res.map_open_in
import com.tripplanner.res.plan_tab_add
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
internal fun PlanTab(state: TripState, model: TripViewModel, onAddPlace: () -> Unit, onOpenPlace: (String) -> Unit) {
    var timeFor by remember { mutableStateOf<PlannedItem?>(null) }
    var dayFor by remember { mutableStateOf<PlannedItem?>(null) }
    var mapFor by remember { mutableStateOf<GeoPoint?>(null) }
    val items = state.dayItems
    val route = state.route

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        when (route) {
            is RouteState.Ready -> item(key = "route-summary") {
                Text(
                    stringResource(
                        Res.string.plan_tab_route,
                        formatDistance(route.route.distanceM),
                        formatDurationSeconds(route.route.durationS),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            // Маршрут считается — на месте строки с итогом переливается заготовка.
            RouteState.Loading -> item(key = "route-summary") {
                Skeleton(Modifier.padding(horizontal = 16.dp, vertical = 15.dp)) { BoneLine(0.55f) }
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
        itemsIndexed(shown, key = { _, planned -> planned.item.id }) { index, planned ->
            val leg = legs?.getOrNull(index - 1)
            PlannedItemRow(
                number = index + 1,
                planned = planned,
                travelHint = leg?.let {
                    stringResource(Res.string.plan_tab_travel, formatDurationSeconds(it.durationS))
                },
                canMoveUp = index > 0,
                canMoveDown = index < shown.lastIndex,
                canChangeDay = state.days.size > 1,
                onClick = { planned.place?.let { onOpenPlace(it.id) } },
                onMove = { delta -> model.moveItem(planned.item.id, delta) },
                onTime = { timeFor = planned },
                onDay = { dayFor = planned },
                // Пункт без координат в картах открыть нечем.
                onOpenInMaps = planned.point()?.let { point -> { mapFor = point } },
                onRemove = { model.removeItem(planned.item.id) },
            )
            HorizontalDivider()
        }
        item(key = "add") {
            Button(onClick = onAddPlace, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Icon(Icons.Default.Add, contentDescription = null)
                Text(stringResource(Res.string.plan_tab_add), Modifier.padding(start = 8.dp))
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

@Composable
private fun PlannedItemRow(
    number: Int,
    planned: PlannedItem,
    travelHint: String?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canChangeDay: Boolean,
    onClick: () -> Unit,
    onMove: (Int) -> Unit,
    onTime: () -> Unit,
    onDay: () -> Unit,
    onOpenInMaps: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text("$number", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            planned.title?.let {
                Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val schedule = listOfNotNull(
                planned.item.startTime?.let(::formatTime),
                planned.item.durationMin?.let(::formatDuration),
            ).joinToString(" · ")
            if (schedule.isNotEmpty()) {
                Text(schedule, style = MaterialTheme.typography.bodyMedium)
            }
            travelHint?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row {
            IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = stringResource(Res.string.item_up))
            }
            IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = stringResource(Res.string.item_down))
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(Res.string.item_actions))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    @Composable
                    fun action(label: String, onPick: () -> Unit) = DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            menuOpen = false
                            onPick()
                        },
                    )
                    action(stringResource(Res.string.item_time), onTime)
                    if (canChangeDay) action(stringResource(Res.string.item_move_day), onDay)
                    onOpenInMaps?.let { action(stringResource(Res.string.map_open_in), it) }
                    action(stringResource(Res.string.item_remove), onRemove)
                }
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
