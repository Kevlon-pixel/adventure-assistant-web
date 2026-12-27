package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tripplanner.ui.keepWordsWhole

/** Вид кнопки: залитая — главное действие, с рамкой — второстепенное, красная — удаление. */
enum class ButtonKind { Main, Second, Danger }

/**
 * Кнопка высотой от 44. Длинная подпись переносится по словам; слово, которому тесно, уменьшает её, а не рвётся.
 *
 * @param busy действие выполняется: вместо значка вращается кольцо, нажатия не принимаются
 */
@Composable
fun RouteButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Main,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val colors = LocalRouteColors.current
    val (fill, content) = when {
        !enabled -> colors.soft to colors.mut
        kind == ButtonKind.Main -> colors.act to colors.onAct
        kind == ButtonKind.Danger -> colors.bad to colors.onBad
        else -> Color.Transparent to colors.ink
    }
    val border = enabled && kind == ButtonKind.Second
    Row(
        modifier = modifier
            .ownWidthInScroll()
            .defaultMinSize(minHeight = MIN_TOUCH)
            .clip(RouteShapes.Control)
            .background(fill)
            .then(if (border) Modifier.border(2.dp, colors.line, RouteShapes.Control) else Modifier)
            .clickable(null, ripple(color = content), enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            if (busy) RouteSpinner() else icon?.let { RouteIcon(it, null, size = 18.dp) }
            val label = text.withHardSpaces()
            Text(
                label,
                Modifier.weight(1f, fill = false).keepWordsWhole(listOf(label), RouteText.t4Bold),
                style = RouteText.t4Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * В прокручиваемом ряду ширина не ограничена, и подпись с `weight` сжалась бы до одной буквы: тогда ширина
 * берётся по содержимому.
 */
internal fun Modifier.ownWidthInScroll(): Modifier = layout { measurable, constraints ->
    val bounded = if (constraints.hasBoundedWidth) {
        constraints
    } else {
        constraints.copy(maxWidth = maxOf(measurable.maxIntrinsicWidth(constraints.maxHeight), constraints.minWidth))
    }
    val placeable = measurable.measure(bounded)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** Текстовая кнопка: подчёркнутая подпись без фона. [danger] — выход и удаление. */
@Composable
fun RouteTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = LocalRouteColors.current
    Box(
        modifier = modifier
            .defaultMinSize(MIN_TOUCH, MIN_TOUCH)
            .clip(RouteShapes.Control)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val label = text.withHardSpaces()
        Text(
            label,
            Modifier.keepWordsWhole(listOf(label), RouteText.t4Bold),
            style = RouteText.t4Bold,
            color = when {
                !enabled -> colors.mut
                danger -> colors.bad
                else -> LocalContentColor.current
            },
            textDecoration = if (enabled) TextDecoration.Underline else null,
            textAlign = TextAlign.Center,
        )
    }
}

/** Подложка кнопки со значком: без неё, цвет фона (на фото и цветной шапке), залитая, залитая красным. */
enum class IconButtonKind { Plain, Surface, Main, Danger }

/**
 * Кнопка со значком 44x44.
 *
 * @param label что делает кнопка: видимой подписи у неё нет
 * @param badge число в углу, например сколько выбрано; null — без него
 * @param compact видна размером 36, а нажимается по-прежнему 44: «+» на фото места
 */
@Composable
fun RouteIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: IconButtonKind = IconButtonKind.Plain,
    enabled: Boolean = true,
    badge: Int? = null,
    compact: Boolean = false,
) = RouteIconButton(icon, label, onClick, modifier, kind, enabled, badge, visible = if (compact) 36.dp else MIN_TOUCH)

/** @param visible размер подложки. Нажимается всё равно не меньше [MIN_TOUCH] */
@Composable
internal fun RouteIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    kind: IconButtonKind,
    enabled: Boolean,
    badge: Int?,
    visible: Dp,
) {
    val colors = LocalRouteColors.current
    val (fill, content) = when (kind) {
        IconButtonKind.Plain -> Color.Transparent to if (enabled) LocalContentColor.current else colors.mut
        IconButtonKind.Surface -> colors.bg to if (enabled) colors.ink else colors.mut
        IconButtonKind.Main -> if (enabled) colors.act to colors.onAct else colors.soft to colors.mut
        IconButtonKind.Danger -> if (enabled) colors.bad to colors.onBad else colors.soft to colors.mut
    }
    Box(modifier) {
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(visible, visible)
                .clip(if (visible < 40.dp) RouteShapes.Chip else RouteShapes.Control)
                .background(fill)
                .clickable(null, ripple(color = content), enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            RouteIcon(icon, label, size = if (visible < MIN_TOUCH) 20.dp else 24.dp, tint = content)
        }
        if (badge != null) {
            // Число уже названо в подписи кнопки, второй раз диктору его читать незачем.
            CountBadge(badge, Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).clearAndSetSemantics {})
        }
    }
}

/** Число в кружке цвета выбора. */
@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier) {
    val colors = LocalRouteColors.current
    LimitedFontScale {
        Box(
            modifier = modifier
                .background(colors.bg, CircleShape)
                .padding(2.dp)
                .background(colors.act, CircleShape)
                .defaultMinSize(18.dp, 18.dp)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("$count", style = RouteText.t6Bold, color = colors.onAct)
        }
    }
}

/** Плитка значка в строке списка и варианте ответа. */
@Composable
fun IconTile(icon: ImageVector, modifier: Modifier = Modifier, selected: Boolean = false, muted: Boolean = false) {
    val colors = LocalRouteColors.current
    Box(
        modifier = modifier.size(40.dp).background(if (selected) colors.act else colors.soft, RouteShapes.Control),
        contentAlignment = Alignment.Center,
    ) {
        RouteIcon(
            icon,
            null,
            size = 22.dp,
            tint = when {
                selected -> colors.onAct
                muted -> colors.mut
                else -> colors.ink
            },
        )
    }
}

/** Номер города или дня в круге 26. */
@Composable
fun NumberDisc(number: Int, colors: CityColors, modifier: Modifier = Modifier, shape: Shape = CircleShape) {
    Box(modifier.size(26.dp).background(colors.line, shape), contentAlignment = Alignment.Center) {
        LimitedFontScale { Text("$number", style = RouteText.t4Number, color = colors.onLine) }
    }
}
