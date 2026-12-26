package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MapStyle
import com.tripplanner.map.ExternalMap
import com.tripplanner.map.pointUrl
import com.tripplanner.model.GeoPoint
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (preview.isNotEmpty()) {
                    Box(Modifier.fillMaxWidth().height(PREVIEW_HEIGHT).clip(RoundedCornerShape(12.dp))) {
                        PlannerMap(markers = preview, style = selected, compact = true, modifier = Modifier.fillMaxSize())
                        // Карта забирала бы движения пальца себе, и на низком экране окно было бы
                        // не прокрутить до вариантов. Образец только показывает вид.
                        Box(Modifier.matchParentSize().pointerInput(Unit) {})
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (style in MapStyle.entries) {
                        FilterChip(
                            selected = style == selected,
                            onClick = { selected = style },
                            label = { Text(stringResource(style.title)) },
                        )
                    }
                }
                hint?.let { Hint(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }, enabled = canConfirm(selected)) { Text(confirmLabel) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(Res.string.action_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) }
            }
        },
    )
}

private val PREVIEW_HEIGHT = 200.dp

/**
 * В каком приложении карт открыть точку. Если выбранного приложения на устройстве нет,
 * те же карты откроются в браузере.
 */
@Composable
internal fun ExternalMapsDialog(point: GeoPoint, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.map_open_in)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (map in ExternalMap.entries) {
                    ListItem(
                        headlineContent = { Text(stringResource(map.title)) },
                        colors = dialogListItemColors(),
                        modifier = Modifier.clickable {
                            onDismiss()
                            // Открыть ссылку нечем — редкость: на устройстве нет даже браузера.
                            runCatching { uriHandler.openUri(map.pointUrl(point)) }
                        },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}
