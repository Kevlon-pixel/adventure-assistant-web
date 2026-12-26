package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedAssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MapArea
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.cover
import com.tripplanner.data.offlineNeeds
import com.tripplanner.model.TravelProfile
import com.tripplanner.res.Res
import com.tripplanner.res.action_back
import com.tripplanner.res.action_delete
import com.tripplanner.res.action_retry
import com.tripplanner.res.offline_cancel
import com.tripplanner.res.offline_cancel_confirm
import com.tripplanner.res.offline_cancel_keeps_text
import com.tripplanner.res.offline_cancel_title
import com.tripplanner.res.offline_download
import com.tripplanner.res.offline_download_confirm
import com.tripplanner.res.offline_download_hint
import com.tripplanner.res.offline_downloading
import com.tripplanner.res.offline_failed
import com.tripplanner.res.offline_redownload
import com.tripplanner.res.offline_remove_text
import com.tripplanner.res.offline_remove_title
import com.tripplanner.res.offline_resume
import com.tripplanner.res.offline_saved
import com.tripplanner.res.offline_saved_title
import com.tripplanner.res.offline_update
import com.tripplanner.res.route_failed
import com.tripplanner.res.route_source_fix
import com.tripplanner.res.route_summary
import com.tripplanner.res.route_summary_approximate
import com.tripplanner.res.trip_start_marker
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import org.jetbrains.compose.resources.stringResource

/** Карта выбранного дня: точка старта, пронумерованные места, линия маршрута и сохранение карты для работы без сети. */
@Composable
internal fun MapTab(state: TripState, model: TripViewModel, onOpenPlace: (String) -> Unit) {
    val items = state.dayItems.orEmpty()
    val start = state.dayStart
    val startLabel = stringResource(Res.string.trip_start_marker)
    val markers = remember(items, start, startLabel) {
        listOfNotNull(start?.let { MapMarker(START_MARKER, it.lat, it.lon, label = startLabel) }) +
            items.mapIndexedNotNull { index, planned ->
                // Идентификатор маркера — id места: по нажатию открывается его карточка.
                planned.point()?.let { MapMarker(planned.place?.id ?: planned.item.id, it.lat, it.lon, label = "${index + 1}") }
            }
    }
    val placeIds = remember(items) { items.mapNotNull { it.place?.id }.toSet() }
    // Образец в окне выбора вида карты показывает всю поездку, а не один день.
    val tripMarkers = remember(state.items, state.trip) {
        state.items.orEmpty().mapNotNull { planned ->
            planned.point()?.let { MapMarker(planned.item.id, it.lat, it.lon) }
        } + state.starts.map { MapMarker(START_MARKER, it.lat, it.lon) }
    }
    val route = state.route

    Column(Modifier.fillMaxSize()) {
        // С крупным шрифтом итог маршрута рядом со способами передвижения не помещается — он уходит на вторую строку.
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            for (option in TravelProfile.entries) {
                FilterChip(
                    selected = option == state.profile,
                    onClick = { model.setProfile(option) },
                    label = { Text(stringResource(option.title)) },
                )
            }
            when (route) {
                is RouteState.Ready -> MetaPill(
                    icon = ClockIcon,
                    text = stringResource(
                        // Сервер остался без маршрутизатора и соединил точки отрезками.
                        if (route.route.approximate) Res.string.route_summary_approximate else Res.string.route_summary,
                        formatDistance(route.route.distanceM),
                        formatDurationSeconds(route.route.durationS),
                    ),
                )
                RouteState.Loading -> Skeleton { Bone(Modifier.width(140.dp).height(32.dp), CircleShape) }
                // Причина с кнопкой рядом со способами передвижения не поместится — она строкой ниже.
                is RouteState.Failed, RouteState.None -> Unit
            }
        }
        if (route is RouteState.Failed) {
            RouteFailure(route.reason, model::retryRoute, Modifier.padding(start = 16.dp, end = 4.dp, bottom = 4.dp))
        }
        (route as? RouteState.Ready)?.route?.attribution?.takeIf { it.isNotBlank() }?.let {
            RouteSource(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
        }
        Box(Modifier.fillMaxSize()) {
            PlannerMap(
                markers = markers,
                route = (route as? RouteState.Ready)?.route?.geometry?.coordinates,
                area = remember(state.trip, state.day) { state.dayCityArea },
                // Сохранённая карта без сети рисуется только в том виде, в котором скачана;
                // пока новая не готова, это вид прежней.
                style = state.offlineMap.style ?: LocalMapStyle.current,
                modifier = Modifier.fillMaxSize(),
                onMarkerClick = { id -> if (id in placeIds) onOpenPlace(id) },
            )
            // Пока в поездке нет ни городов, ни точек с координатами, сохранять нечего.
            val needs = remember(state.items, state.trip) { state.mapNeeds }
            if (needs.isNotEmpty()) {
                OfflineMapControl(
                    state = state.offlineMap,
                    needs = needs,
                    preview = tripMarkers,
                    model = model,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 4.dp),
                )
            }
        }
    }
}

/** Окрестность города выбранного дня — та же, что сохраняется для работы без сети; null — города нет. */
internal val TripState.dayCityArea: MapArea?
    get() = dayCities.getOrNull(day)?.let { offlineNeeds(emptyList(), emptyList(), listOf(it)).single() }

/** Чьи данные в маршруте: подпись от сервера ведёт к условиям, рядом — где исправить ошибку на карте. */
@Composable
private fun RouteSource(attribution: String, modifier: Modifier = Modifier) {
    val fix = stringResource(Res.string.route_source_fix)
    val links = TextLinkStyles(
        SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline),
    )
    Text(
        buildAnnotatedString {
            withLink(LinkAnnotation.Url(OSM_COPYRIGHT_URL, links)) { append(attribution) }
            append(" · ")
            withLink(LinkAnnotation.Url(OSM_FIX_URL, links)) { append(fix) }
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Почему маршрут не построен, и кнопка повтора. */
@Composable
internal fun RouteFailure(reason: UiText, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(Res.string.route_failed, reason.resolve()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) { Text(stringResource(Res.string.action_retry)) }
    }
}

/** Поверх карты: сохранить карту поездки для работы без сети, ход загрузки, удаление. */
@Composable
private fun OfflineMapControl(
    state: OfflineMapState,
    needs: List<MapArea>,
    preview: List<MapMarker>,
    model: TripViewModel,
    modifier: Modifier = Modifier,
) {
    var confirmingRemoval by remember { mutableStateOf(false) }
    var choosingStyle by rememberSaveable { mutableStateOf(false) }
    val defaultStyle = LocalMapStyle.current
    val saved = state as? OfflineMapState.Saved
    val outdated = remember(saved, needs) { saved != null && !saved.areas.cover(needs) }

    // Начатую и брошенную загрузку можно и продолжить, и стереть.
    val removeChip = @Composable {
        MapChip(stringResource(Res.string.action_delete), Icons.Default.Delete) { confirmingRemoval = true }
    }

    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            OfflineMapState.Unknown -> Unit
            OfflineMapState.NotSaved -> MapChip(stringResource(Res.string.offline_download), DownloadIcon) {
                choosingStyle = true
            }
            is OfflineMapState.Downloading -> ElevatedAssistChip(
                onClick = { confirmingRemoval = true },
                label = { Text(stringResource(Res.string.offline_downloading, state.percent)) },
                leadingIcon = {
                    CircularProgressIndicator(
                        progress = { state.fraction },
                        modifier = Modifier.size(CHIP_ICON),
                        strokeWidth = 2.dp,
                    )
                },
                trailingIcon = {
                    Icon(Icons.Default.Close, stringResource(Res.string.offline_cancel), Modifier.size(CHIP_ICON))
                },
            )
            is OfflineMapState.Paused -> {
                MapChip(stringResource(Res.string.offline_resume, state.percent), DownloadIcon, model::resumeMapDownload)
                removeChip()
            }
            is OfflineMapState.Saved -> {
                MapChip(stringResource(Res.string.offline_saved, formatBytes(state.bytes)), Icons.Default.Check) {
                    choosingStyle = true
                }
                // В поездку добавили место или город за границей сохранённых участков.
                if (outdated) {
                    MapChip(stringResource(Res.string.offline_update), Icons.Default.Refresh) {
                        model.downloadMap(state.style ?: defaultStyle)
                    }
                }
            }
            is OfflineMapState.Failed -> {
                MapChip(stringResource(Res.string.offline_failed), Icons.Default.Refresh, model::resumeMapDownload)
                removeChip()
            }
        }
    }

    if (choosingStyle) {
        MapStyleDialog(
            title = stringResource(if (saved == null) Res.string.offline_download else Res.string.offline_saved_title),
            confirmLabel = stringResource(
                if (saved == null) Res.string.offline_download_confirm else Res.string.offline_redownload,
            ),
            initial = saved?.style ?: defaultStyle,
            preview = preview,
            hint = stringResource(Res.string.offline_download_hint),
            // Скачивать заново то же самое незачем: только другой вид или выросшую поездку.
            canConfirm = { style -> saved == null || style != saved.style || outdated },
            onDismiss = { choosingStyle = false },
            onConfirm = { style ->
                choosingStyle = false
                model.downloadMap(style)
            },
            onDelete = if (saved == null) {
                null
            } else {
                {
                    choosingStyle = false
                    model.removeMap()
                }
            },
        )
    }

    // Пока окно открыто, карта могла скачаться: отменять уже нечего.
    if (confirmingRemoval && saved == null) {
        val cancelling = state is OfflineMapState.Downloading || state.hasPrevious
        AlertDialog(
            onDismissRequest = { confirmingRemoval = false },
            title = {
                Text(
                    stringResource(if (cancelling) Res.string.offline_cancel_title else Res.string.offline_remove_title),
                )
            },
            text = {
                Text(
                    stringResource(
                        if (state.hasPrevious) Res.string.offline_cancel_keeps_text else Res.string.offline_remove_text,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingRemoval = false
                    model.cancelMapDownload()
                }) {
                    Text(stringResource(if (cancelling) Res.string.offline_cancel_confirm else Res.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRemoval = false }) { Text(stringResource(Res.string.action_back)) }
            },
        )
    }
}

@Composable
private fun MapChip(label: String, icon: ImageVector, onClick: () -> Unit) {
    ElevatedAssistChip(
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null, Modifier.size(CHIP_ICON)) },
    )
}

private val CHIP_ICON = 18.dp

/** Отличается от id мест: нажатие на точку старта ничего не открывает. */
private const val START_MARKER = "start"

private const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
private const val OSM_FIX_URL = "https://www.openstreetmap.org/fixthemap"

private val OfflineMapState.Downloading.percent: Int get() = (fraction * 100).toInt()
private val OfflineMapState.Paused.percent: Int get() = (fraction * 100).toInt()
