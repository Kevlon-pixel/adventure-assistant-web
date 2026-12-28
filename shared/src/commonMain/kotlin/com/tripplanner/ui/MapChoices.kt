package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MapStyle
import com.tripplanner.map.ExternalMap
import com.tripplanner.map.pointUrl
import com.tripplanner.map.searchUrl
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_delete
import com.tripplanner.res.external_map_2gis
import com.tripplanner.res.external_map_google
import com.tripplanner.res.external_map_yandex
import com.tripplanner.res.map_open_in
import com.tripplanner.res.map_style_bright
import com.tripplanner.res.map_style_dark
import com.tripplanner.res.map_style_light
import com.tripplanner.res.map_style_standard
import com.tripplanner.res.place_reviews
import com.tripplanner.res.place_reviews_hint
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.RouteChip
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteSheet
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.ScreenPadding
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

val MapStyle.title: StringResource
    get() = when (this) {
        MapStyle.Standard -> Res.string.map_style_standard
        MapStyle.Bright -> Res.string.map_style_bright
        MapStyle.Light -> Res.string.map_style_light
        MapStyle.Dark -> Res.string.map_style_dark
    }

val ExternalMap.title: StringResource
    get() = when (this) {
        ExternalMap.Yandex -> Res.string.external_map_yandex
        ExternalMap.TwoGis -> Res.string.external_map_2gis
        ExternalMap.Google -> Res.string.external_map_google
    }

/**
 * Выбор вида карты. Над вариантами — живая карта в выбранном виде: видно, как она будет выглядеть.
 *
 * @param preview что показать на образце; пусто — образца нет, только варианты
 * @param canConfirm можно ли подтвердить этот вариант: например, нет смысла заново
 *   скачивать карту в том же виде
 * @param onDelete задан, когда окно открыто для уже сохранённой карты: её можно и удалить
 */
@Composable
internal fun MapStyleDialog(
    title: String,
    confirmLabel: String,
    initial: MapStyle,
    preview: List<MapMarker>,
    onDismiss: () -> Unit,
    onConfirm: (MapStyle) -> Unit,
    hint: String? = null,
    canConfirm: (MapStyle) -> Boolean = { true },
    onDelete: (() -> Unit)? = null,
) {
    var selected by rememberSaveable { mutableStateOf(initial) }
    RouteDialog(
        title = title,
        onDismiss = onDismiss,
        confirm = DialogAction(confirmLabel, enabled = canConfirm(selected)) { onConfirm(selected) },
        dismiss = DialogAction(stringResource(Res.string.action_cancel), onClick = onDismiss),
    ) {
        if (preview.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(PREVIEW_HEIGHT).clip(RouteShapes.Control)) {
                PlannerMap(markers = preview, style = selected, compact = true, modifier = Modifier.fillMaxSize())
                // Карта забирала бы движения пальца себе, и на низком экране окно было бы
                // не прокрутить до вариантов. Образец только показывает вид.
                Box(Modifier.matchParentSize().pointerInput(Unit) {})
            }
        }
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (style in MapStyle.entries) {
                RouteChip(stringResource(style.title), style == selected, { selected = style }, role = Role.RadioButton)
            }
        }
        hint?.let { Hint(it) }
        onDelete?.let { RouteTextButton(stringResource(Res.string.action_delete), it, danger = true) }
    }
}

private val PREVIEW_HEIGHT = 200.dp

/**
 * В каком приложении карт открыть точку. Если выбранного приложения на устройстве нет,
 * те же карты откроются в браузере.
 */
@Composable
internal fun ExternalMapsDialog(point: GeoPoint, onDismiss: () -> Unit) {
    RouteSheet(title = stringResource(Res.string.map_open_in), onDismiss = onDismiss) {
        ExternalMapRows(url = { it.pointUrl(point) }, onDismiss = onDismiss)
    }
}

/**
 * В каких картах посмотреть отзывы о месте. Своих оценок и отзывов в приложении нет.
 *
 * @param onFailed открыть ссылку на устройстве нечем
 */
@Composable
internal fun ReviewsSheet(place: Place, onDismiss: () -> Unit, onFailed: () -> Unit) {
    RouteSheet(title = stringResource(Res.string.place_reviews), onDismiss = onDismiss) {
        Box(Modifier.padding(start = ScreenPadding, end = ScreenPadding, bottom = 8.dp)) {
            Hint(stringResource(Res.string.place_reviews_hint))
        }
        ExternalMapRows(url = { it.searchUrl(place) }, onDismiss = onDismiss, onFailed = onFailed)
    }
}

/** Строка на каждые карты, для которых есть ссылка. */
@Composable
private fun ExternalMapRows(url: (ExternalMap) -> String?, onDismiss: () -> Unit, onFailed: () -> Unit = {}) {
    val uriHandler = LocalUriHandler.current
    val links = ExternalMap.entries.mapNotNull { map -> url(map)?.let { map to it } }
    links.forEachIndexed { index, (map, link) ->
        RouteRow(
            title = stringResource(map.title),
            onClick = {
                onDismiss()
                // Открыть ссылку нечем — редкость: на устройстве нет даже браузера.
                runCatching { uriHandler.openUri(link) }.onFailure { onFailed() }
            },
            divider = index < links.lastIndex,
        )
    }
}
