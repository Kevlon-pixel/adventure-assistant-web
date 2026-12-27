package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.tripplanner.res.Res
import com.tripplanner.res.action_clear
import org.jetbrains.compose.resources.stringResource

/**
 * Поле ввода: подпись внутри рамки над текстом.
 *
 * @param error что не так: поле краснеет, текст встаёт под ним со значком. Вытесняет [hint]
 * @param hint пояснение под полем, например предел длины
 * @param contentType что подставляет автозаполнение: почта, пароль, имя
 * @param trailing что стоит справа внутри рамки, обычно [RouteIconButton]
 */
@Composable
fun RouteField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    contentType: ContentType? = null,
) {
    val colors = LocalRouteColors.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val frame = when {
        error != null -> colors.bad
        !enabled -> colors.line
        focused -> colors.act
        else -> colors.mut
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().visibleInDialog(focused).semantics {
                if (error != null) error(error)
                contentType?.let { this.contentType = it }
            },
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = RouteText.t4Bold.copy(color = if (enabled) colors.ink else colors.mut),
            cursorBrush = SolidColor(colors.act),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            interactionSource = interaction,
            decorationBox = { field ->
                Row(
                    modifier = Modifier
                        .border(if (focused) 3.dp else 2.dp, frame, RouteShapes.Control)
                        .padding(start = 12.dp, end = if (trailing == null) 12.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(label, style = RouteText.t5, color = if (error != null) colors.bad else colors.mut)
                        Box(Modifier.heightIn(min = 24.dp), contentAlignment = Alignment.CenterStart) { field() }
                    }
                    trailing?.invoke()
                }
            },
        )
        if (error != null) {
            FieldError(error)
        } else if (hint != null) {
            Text(hint.withHardSpaces(), style = RouteText.t5, color = colors.mut)
        }
    }
}

/** Сообщение об ошибке под полем или формой: значок и текст цветом ошибки. */
@Composable
fun FieldError(text: String, modifier: Modifier = Modifier) {
    val bad = LocalRouteColors.current.bad
    Row(
        // Экранный диктор читает ошибку, как только она появилась.
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FirstLine(RouteText.t5) { RouteIcon(RouteIcons.Warning, null, size = 18.dp, tint = bad) }
        Text(text.withHardSpaces(), style = RouteText.t5, color = bad)
    }
}

/**
 * Строка поиска с крестиком. На цветной шапке [RouteHeader] сама становится цвета фона.
 *
 * @param placeholder подсказка в пустом поле, она же подпись для экранного диктора
 */
@Composable
fun RouteSearch(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = LocalRouteColors.current
    val sign = LocalSign.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        // Подсказка пропадает с первой буквой, а подпись для экранного диктора нужна всегда.
        modifier = modifier.semantics { contentDescription = placeholder },
        singleLine = true,
        textStyle = RouteText.t4Bold.copy(color = colors.ink),
        cursorBrush = SolidColor(colors.act),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = keyboardActions,
        interactionSource = interaction,
        decorationBox = { field ->
            Row(
                modifier = Modifier
                    .background(if (sign != null) colors.bg else colors.soft, RouteShapes.Control)
                    .border(3.dp, if (focused) sign?.onSign ?: colors.act else Color.Transparent, RouteShapes.Control)
                    .defaultMinSize(minHeight = MIN_TOUCH)
                    .padding(start = 14.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RouteIcon(RouteIcons.Search, null, size = 20.dp, tint = colors.ink)
                Box(Modifier.weight(1f).padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = RouteText.t4, color = colors.mut)
                    field()
                }
                if (value.isNotEmpty()) {
                    CompositionLocalProvider(LocalContentColor provides colors.ink) {
                        RouteIconButton(RouteIcons.Close, stringResource(Res.string.action_clear), { onValueChange("") })
                    }
                }
            }
        },
    )
}
