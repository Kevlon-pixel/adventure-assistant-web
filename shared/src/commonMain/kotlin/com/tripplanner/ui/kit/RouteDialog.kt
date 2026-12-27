package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.tripplanner.res.Res
import com.tripplanner.res.action_close
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Ниже этой высоты, при обычном шрифте, кнопки окна не закрепляются. */
private val PINNED_BUTTONS_HEIGHT = 240.dp

/** Кнопка окна. [danger] — удаление или потеря данных. */
class DialogAction(
    val text: String,
    val enabled: Boolean = true,
    val danger: Boolean = false,
    val busy: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Окно по центру экрана. Содержимое прокручивается, кнопки закреплены. Когда места мало, например над
 * клавиатурой на повёрнутом телефоне, кнопки прокручиваются вместе с содержимым: иначе не видно поля ввода.
 *
 * @param confirm главное действие, справа
 * @param dismiss отказ, слева; null — кнопка одна
 * @param text пояснение под заголовком
 * @param content что ещё в окне. Поля 16 по бокам уже заданы
 */
@Composable
fun RouteDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: DialogAction?,
    dismiss: DialogAction? = null,
    text: String? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Dialog(onDismiss, fullScreenDialog) {
        RemoveSystemShade()
        StatusBarIcons(light = true)
        val outer = LocalRouteColors.current
        ProvideRouteColors(outer.onDialog()) {
            val colors = LocalRouteColors.current
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .background(colors.shade)
                    .pointerInput(onDismiss) { detectTapGestures { onDismiss() } }
                    .safeDrawingPadding()
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Меняются только модификаторы: при другой разметке поле создалось бы заново и потеряло фокус.
                val tight = maxHeight < PINNED_BUTTONS_HEIGHT * LocalDensity.current.fontScale.coerceAtLeast(1f)
                val windowScroll = rememberScrollState()
                val contentScroll = rememberScrollState()
                CompositionLocalProvider(
                    LocalContentColor provides colors.ink,
                    LocalTextStyle provides RouteText.t4,
                    LocalDialogRoom provides maxHeight,
                ) {
                    Column(
                        Modifier
                            .widthIn(max = 480.dp)
                            .fillMaxWidth()
                            .background(colors.dialog, RouteShapes.Dialog)
                            // Нажатие мимо кнопок внутри окна его не закрывает.
                            .pointerInput(Unit) { detectTapGestures {} }
                            .semantics { paneTitle = title }
                            .then(if (tight) Modifier.verticalScroll(windowScroll) else Modifier)
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                    ) {
                        Column(
                            if (tight) Modifier else Modifier.weight(1f, fill = false).verticalScroll(contentScroll),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RouteTitle(title, Modifier.semantics { heading() }, RouteText.t2, fit = true)
                            text?.let { Text(it.withHardSpaces()) }
                            content?.invoke(this)
                        }
                        if (confirm != null || dismiss != null) {
                            ActionPair(Modifier.padding(top = 20.dp)) {
                                dismiss?.let { DialogButton(it, if (it.danger) ButtonKind.Danger else ButtonKind.Second) }
                                confirm?.let { DialogButton(it, if (it.danger) ButtonKind.Danger else ButtonKind.Main) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Высота, доступная окну: уменьшается, пока открывается клавиатура. null — поле не в окне. */
private val LocalDialogRoom = compositionLocalOf<Dp?> { null }

/** Поле в окне остаётся на виду, когда открылась клавиатура, а не только после первого символа. */
@Composable
internal fun Modifier.visibleInDialog(focused: Boolean): Modifier {
    val room = LocalDialogRoom.current ?: return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(focused, room) {
        if (!focused) return@LaunchedEffect
        // Окно сначала должно принять новую высоту.
        withFrameNanos {}
        requester.bringIntoView()
    }
    return bringIntoViewRequester(requester)
}

@Composable
private fun DialogButton(action: DialogAction, kind: ButtonKind) {
    RouteButton(action.text, action.onClick, kind = kind, enabled = action.enabled, busy = action.busy)
}

/**
 * Две кнопки в ряд, поровну, пока подписи помещаются в одну строку: длинной можно занять больше половины.
 * Вдвоём не помещаются — встают друг под друга.
 */
@Composable
fun ActionPair(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val count = measurables.size.coerceAtLeast(1)
        val room = width - gap * (count - 1)
        val needed = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val inRow = needed.sum() <= room
        val equal = needed.all { it <= room / count }
        val spare = (room - needed.sum()) / count
        val buttons = measurables.mapIndexed { i, button ->
            val share = if (equal) room / count else needed[i] + spare
            button.measure(Constraints.fixedWidth(if (inRow) share else width))
        }
        val height = if (inRow) {
            buttons.maxOfOrNull { it.height } ?: 0
        } else {
            buttons.sumOf { it.height } + gap * (buttons.size - 1)
        }
        layout(width, height) {
            var offset = 0
            for (button in buttons) {
                if (inRow) button.placeRelative(offset, 0) else button.placeRelative(0, offset)
                offset += (if (inRow) button.width else button.height) + gap
            }
        }
    }
}

/** Шторка занимает не больше этой доли экрана: видно, поверх чего она открыта. */
private const val SHEET_HEIGHT = 0.88f

/**
 * Шторка снизу: заголовок, крестик и содержимое. Меню «⋮» — она же со строками [RouteRow].
 *
 * @param scroll false — содержимое прокручивается само, например `LazyColumn`
 * @param footer кнопки под содержимым, обычно [ActionPair]: видны при любой прокрутке
 */
@Composable
fun RouteSheet(
    title: String,
    onDismiss: () -> Unit,
    scroll: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val outer = LocalRouteColors.current
    val state = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val maxHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * SHEET_HEIGHT
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RouteShapes.Sheet,
        containerColor = outer.dialog,
        contentColor = outer.ink,
        tonalElevation = 0.dp,
        scrimColor = outer.shade,
        dragHandle = null,
        properties = sheetProperties(lightSheet = outer.dialog.luminance() > 0.5f),
    ) {
        StatusBarIcons(light = true)
        ProvideRouteColors(outer.onDialog()) {
            CompositionLocalProvider(LocalTextStyle provides RouteText.t4) {
                Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).padding(top = 16.dp, bottom = 8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RouteTitle(title, Modifier.weight(1f).semantics { heading() }, RouteText.t2, fit = true)
                        RouteIconButton(RouteIcons.Close, stringResource(Res.string.action_close), {
                            scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
                        })
                    }
                    val body = Modifier.weight(1f, fill = false)
                    Column(if (scroll) body.verticalScroll(rememberScrollState()) else body, content = content)
                    footer?.let { Box(Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp)) { it() } }
                }
            }
        }
    }
}
