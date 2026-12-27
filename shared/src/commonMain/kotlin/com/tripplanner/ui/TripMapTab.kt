package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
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
import com.tripplanner.res.trip_start_marker
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.IconButtonKind
import com.tripplanner.ui.kit.LARGE_TEXT
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteBanner
import com.tripplanner.ui.kit.RouteChip
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteSpinner
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.withHardSpaces
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.expressions.dsl.const

/** Карта выбранного дня: точка старта, пронумерованные места, линия маршрута и сохранение карты для работы без сети. */
@Composable
internal fun MapTab(state: TripState, colors: CityColors, model: TripViewModel, onOpenPlace: (String) -> Unit) {
    val items = state.dayItems.orEmpty()
    val start = state.dayStart
    val startLabel = stringResource(Res.string.trip_start_marker)
    val markers = remember(items, start, startLabel) {
        listOfNotNull(start?.let { MapMarker(START_MARKER, it.lat, it.lon, label = startLabel, kind = MarkerKind.Start) }) +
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
    val shown = route.shown

    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = ScreenPadding, top = 8.dp, end = ScreenPadding, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in TravelProfile.entries) {
                    RouteChip(
                        text = stringResource(option.title),
                        selected = option == state.profile,
                        onClick = { model.setProfile(option) },
                        role = Role.RadioButton,
                    )
                }
            }
            when (route) {
                is RouteState.Ready -> if (shown != null) {
                    Column {
                        val text = roadText(shown.distanceM, shown.durationS, shown.approximate)
                        Text(text.withHardSpaces(), style = RouteText.t4Bold)
                        shown.attribution?.takeIf { it.isNotBlank() }?.let { RouteSource(it) }
                    }
                }
                RouteState.Loading -> Skeleton { Bone(Modifier.width(140.dp).height(20.dp)) }
                is RouteState.Failed -> RouteFailure(route.reason, model::retryRoute)
                RouteState.None -> Unit
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            PlannerMap(
                markers = markers,
                route = shown?.geometry?.coordinates,
                area = remember(state.trip, state.day) { state.dayCityArea },
                // Сохранённая карта без сети рисуется только в том виде, в котором скачана;
                // пока новая не готова, это вид прежней.
                style = state.offlineMap.style ?: LocalMapStyle.current,
                modifier = Modifier.fillMaxSize(),
                colors = colors,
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
                    iconOnly = maxWidth < 340.dp || LocalDensity.current.fontScale >= LARGE_TEXT,
                    modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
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
    val links = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
    Text(
        buildAnnotatedString {
            withLink(LinkAnnotation.Url(OSM_COPYRIGHT_URL, links)) { append(attribution) }
            append(", ")
            withLink(LinkAnnotation.Url(OSM_FIX_URL, links)) { append(fix.replaceFirstChar { it.lowercase() }) }
        },
        style = RouteText.t5,
        color = LocalRouteColors.current.mut,
        modifier = modifier,
    )
}

/** Почему маршрут не построен, и кнопка повтора. */
@Composable
internal fun RouteFailure(reason: UiText, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    RouteBanner(
        text = stringResource(Res.string.route_failed, reason.resolve()),
        icon = RouteIcons.Offline,
        modifier = modifier,
        action = stringResource(Res.string.action_retry) to onRetry,
    )
}

/**
 * Поверх карты: сохранить карту поездки для работы без сети, ход загрузки, удаление.
 *
 * @param iconOnly карта узкая: у кнопки «Скачать карту» остаётся только значок
 */
@Composable
private fun OfflineMapControl(
    state: OfflineMapState,
    needs: List<MapArea>,
    preview: List<MapMarker>,
    model: TripViewModel,
    iconOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    var confirmingRemoval by remember { mutableStateOf(false) }
    var choosingStyle by rememberSaveable { mutableStateOf(false) }
    val defaultStyle = LocalMapStyle.current
    val saved = state as? OfflineMapState.Saved
    val outdated = remember(saved, needs) { saved != null && !saved.areas.cover(needs) }

    // Начатую и брошенную загрузку можно и продолжить, и стереть.
    val removeChip = @Composable {
        MapChip(stringResource(Res.string.action_delete), RouteIcons.Delete) { confirmingRemoval = true }
    }

    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (state) {
            OfflineMapState.Unknown -> Unit
            OfflineMapState.NotSaved -> {
                val label = stringResource(Res.string.offline_download)
                if (iconOnly) {
                    RouteIconButton(
                        RouteIcons.Download,
                        label,
                        { choosingStyle = true },
                        Modifier.border(2.dp, LocalRouteColors.current.line, RouteShapes.Control),
                        kind = IconButtonKind.Surface,
                    )
                } else {
                    MapChip(label, RouteIcons.Download) { choosingStyle = true }
                }
            }
            is OfflineMapState.Downloading -> MapChip(
                label = stringResource(Res.string.offline_downloading, state.percent),
                icon = null,
                action = stringResource(Res.string.offline_cancel),
            ) { confirmingRemoval = true }
            is OfflineMapState.Paused -> {
                MapChip(
                    stringResource(Res.string.offline_resume, state.percent),
                    RouteIcons.Download,
                    onClick = model::resumeMapDownload,
                )
                removeChip()
            }
            is OfflineMapState.Saved -> {
                MapChip(stringResource(Res.string.offline_saved, formatBytes(state.bytes)), RouteIcons.Check) {
                    choosingStyle = true
                }
                // В поездку добавили место или город за границей сохранённых участков.
                if (outdated) {
                    MapChip(stringResource(Res.string.offline_update), RouteIcons.Refresh) {
                        model.downloadMap(state.style ?: defaultStyle)
                    }
                }
            }
            is OfflineMapState.Failed -> {
                MapChip(stringResource(Res.string.offline_failed), RouteIcons.Refresh, onClick = model::resumeMapDownload)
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
        RouteDialog(
            title = stringResource(if (cancelling) Res.string.offline_cancel_title else Res.string.offline_remove_title),
            text = stringResource(
                if (state.hasPrevious) Res.string.offline_cancel_keeps_text else Res.string.offline_remove_text,
            ),
            onDismiss = { confirmingRemoval = false },
            confirm = DialogAction(
                stringResource(if (cancelling) Res.string.offline_cancel_confirm else Res.string.action_delete),
                danger = true,
            ) {
                confirmingRemoval = false
                model.cancelMapDownload()
            },
            dismiss = DialogAction(stringResource(Res.string.action_back)) { confirmingRemoval = false },
        )
    }
}

/**
 * Кнопка поверх карты.
 *
 * @param icon null — загрузка идёт: вместо значка кольцо, справа крестик
 * @param action что делает нажатие, если это не ясно из подписи
 */
@Composable
private fun MapChip(label: String, icon: ImageVector?, action: String? = null, onClick: () -> Unit) {
    val colors = LocalRouteColors.current
    Row(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RouteShapes.Control)
            .background(colors.bg)
            .border(2.dp, colors.line, RouteShapes.Control)
            .clickable(onClickLabel = action, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon == null) RouteSpinner(size = CHIP_ICON) else RouteIcon(icon, null, size = CHIP_ICON)
        Text(label.withHardSpaces(), Modifier.weight(1f, fill = false), style = RouteText.t4Bold)
        if (icon == null) RouteIcon(RouteIcons.Close, action, size = CHIP_ICON)
    }
}

private val CHIP_ICON = 18.dp

/** Отличается от id мест: нажатие на точку старта ничего не открывает. */
private const val START_MARKER = "start"

private const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
private const val OSM_FIX_URL = "https://www.openstreetmap.org/fixthemap"

private val OfflineMapState.Downloading.percent: Int get() = (fraction * 100).toInt()
private val OfflineMapState.Paused.percent: Int get() = (fraction * 100).toInt()
