package com.tripplanner.ui.kit

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_done
import com.tripplanner.res.kit_hour
import com.tripplanner.res.kit_hour_less
import com.tripplanner.res.kit_hour_more
import com.tripplanner.res.kit_minute
import com.tripplanner.res.kit_minute_less
import com.tripplanner.res.kit_minute_more
import com.tripplanner.ui.keepWordsWhole
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

/** Шаг кнопок минут. Точную минуту вводят цифрами. */
private const val MINUTE_STEP = 5

/**
 * Выбор времени суток. Кнопки меняют час на один и минуты на пять, число между ними можно ввести с
 * клавиатуры: доступна любая минута.
 *
 * @param initial с чего начать
 * @param reset подпись и действие «без времени»; null — сбрасывать нечего
 */
@Composable
fun RouteTimeDialog(
    title: String,
    initial: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
    reset: Pair<String, () -> Unit>? = null,
) {
    var hour by rememberSaveable { mutableIntStateOf(initial.hour) }
    var minute by rememberSaveable { mutableIntStateOf(initial.minute) }
    val hours = stringResource(Res.string.kit_hour)
    val minutes = stringResource(Res.string.kit_minute)
    val units = listOf(hours, minutes)
    RouteDialog(
        title = title,
        onDismiss = onDismiss,
        confirm = DialogAction(stringResource(Res.string.action_done)) { onConfirm(LocalTime(hour, minute)) },
        dismiss = DialogAction(stringResource(Res.string.action_cancel), onClick = onDismiss),
    ) {
        StepperRow(
            lessLabel = stringResource(Res.string.kit_hour_less),
            moreLabel = stringResource(Res.string.kit_hour_more),
            onLess = { hour = stepInCircle(hour, -1, HOURS) },
            onMore = { hour = stepInCircle(hour, 1, HOURS) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Digits(hour, HOURS, hours, units, Modifier.weight(1f)) { hour = it }
        }
        StepperRow(
            lessLabel = stringResource(Res.string.kit_minute_less, MINUTE_STEP),
            moreLabel = stringResource(Res.string.kit_minute_more, MINUTE_STEP),
            onLess = { minute = stepInCircle(minute, -MINUTE_STEP, MINUTES) },
            onMore = { minute = stepInCircle(minute, MINUTE_STEP, MINUTES) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Digits(minute, MINUTES, minutes, units, Modifier.weight(1f)) { minute = it }
        }
        reset?.let { (label, onReset) -> RouteTextButton(label, onReset) }
    }
}

private const val HOURS = 24
private const val MINUTES = 60

/** Следующее деление шкалы по кругу: после 23 часов идёт 0, после 47 минут — 50, а не 52. */
internal fun stepInCircle(value: Int, step: Int, size: Int): Int {
    val next = if (step > 0) (value / step + 1) * step else (value - 1).floorDiv(-step) * -step
    return next.mod(size)
}

/**
 * Число, которое можно ввести: две цифры меньше [size]. Недопустимый ввод не принимается.
 *
 * @param units подписи всех строк окна: место под подпись одинаковое, и поля стоят друг под другом
 */
@Composable
private fun Digits(
    value: Int,
    size: Int,
    unit: String,
    units: List<String>,
    modifier: Modifier,
    onChange: (Int) -> Unit,
) {
    val colors = LocalRouteColors.current
    fun shown(number: Int) = number.toString().padStart(2, '0')
    var text by remember { mutableStateOf(TextFieldValue(shown(value))) }
    var focused by remember { mutableStateOf(false) }
    val taps = remember { MutableInteractionSource() }
    // Число в поле всегда выделено целиком: новое вводится поверх прежнего, а не третьей цифрой.
    // Число поменяли кнопками. Пока его вводят, «7» не превращается в «07» под пальцами.
    if ((text.text.toIntOrNull() ?: 0) != value) text = TextFieldValue(shown(value), TextRange(0, 2))
    LaunchedEffect(taps) {
        taps.interactions.collect {
            if (it is PressInteraction.Release) {
                // Касание само ставит курсор, поэтому выделять нужно после него.
                withFrameNanos {}
                text = text.copy(selection = TextRange(0, text.text.length))
            }
        }
    }
    val style = RouteText.time.copy(color = colors.ink, textAlign = TextAlign.Center)
    val width = with(LocalDensity.current) { style.fontSize.toDp() * 2 + 24.dp }
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { typed ->
                val number = if (typed.text.isEmpty()) 0 else typed.text.toIntOrNull()
                if (typed.text.length <= 2 && typed.text.all { it in '0'..'9' } && number != null && number < size) {
                    text = typed
                    onChange(number)
                }
            },
            singleLine = true,
            interactionSource = taps,
            textStyle = style,
            cursorBrush = SolidColor(colors.act),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            modifier = Modifier
                .visibleInDialog(focused)
                .width(width)
                .semantics { contentDescription = unit }
                .onFocusChanged { state ->
                    if (state.isFocused && !focused) text = text.copy(selection = TextRange(0, text.text.length))
                    if (!state.isFocused && focused) text = TextFieldValue(shown(value))
                    focused = state.isFocused
                },
            decorationBox = { field ->
                Box(
                    Modifier
                        .border(if (focused) 3.dp else 2.dp, if (focused) colors.act else colors.line, RouteShapes.Control)
                        .heightIn(min = MIN_TOUCH),
                    contentAlignment = Alignment.Center,
                ) { field() }
            },
        )
        val measurer = rememberTextMeasurer()
        val widest = units.maxOf { measurer.measure(it, RouteText.t4).size.width }
        Text(
            unit,
            Modifier
                .weight(1f, fill = false)
                .padding(end = 4.dp)
                .width(with(LocalDensity.current) { widest.toDp() })
                .keepWordsWhole(units, RouteText.t4),
            style = RouteText.t4,
            color = colors.mut,
        )
    }
}
