package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Поля экрана. */
val ScreenPadding = 16.dp

/** Толщина рамок и разделителей. */
internal val LINE = 2.dp

/**
 * Строка списка: значок, название, пояснение и то, что справа. Заменяет `ListItem` и `Card` со строками.
 *
 * @param icon значок слева; [tile] кладёт его на плитку, как в настройках
 * @param leading своё содержимое вместо значка: номер города, полоски цветов
 * @param danger удаление и выход: всё цветом ошибки
 * @param arrow стрелка справа — строка ведёт на другой экран
 * @param divider линия под строкой; у последней её нет
 * @param inset поля слева и справа; нажатие при этом подсвечивает строку до края
 */
@Composable
fun RouteRow(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    subtitle: String? = null,
    icon: ImageVector? = null,
    tile: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    arrow: Boolean = false,
    divider: Boolean = true,
    inset: Dp = ScreenPadding,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRouteColors.current
    val content = when {
        !enabled -> colors.mut
        danger -> colors.bad
        else -> colors.ink
    }
    val click = onClick?.let { Modifier.clickable(enabled = enabled, role = Role.Button, onClick = it) } ?: Modifier
    CompositionLocalProvider(LocalContentColor provides content) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(modifier)
                .then(click)
                .then(if (divider) Modifier.bottomLine(inset) else Modifier)
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = inset, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                leading != null -> leading()
                icon == null -> Unit
                tile -> IconTile(icon, muted = !enabled)
                else -> RouteIcon(icon, null)
            }
            Column(Modifier.weight(1f)) {
                RouteTitle(title, style = if (tile) RouteText.t3 else RouteText.t4Bold, fit = true)
                subtitle?.let { Text(it.withHardSpaces(), style = RouteText.t5, color = colors.mut) }
            }
            trailing?.invoke()
            if (arrow) RouteIcon(RouteIcons.Right, null)
        }
    }
}

/** Линия 2 dp по нижнему краю. [inset] — отступ от краёв экрана. */
@Composable
fun Modifier.bottomLine(inset: Dp = 0.dp): Modifier {
    val color = LocalRouteColors.current.line
    return drawBehind {
        val thick = LINE.toPx()
        drawRect(color, Offset(inset.toPx(), size.height - thick), Size(size.width - inset.toPx() * 2, thick))
    }
}

/** Линия 2 dp по верхнему краю: закреплённая внизу полоса, меню. */
@Composable
fun Modifier.topLine(): Modifier {
    val color = LocalRouteColors.current.line
    return drawBehind { drawRect(color, size = Size(size.width, LINE.toPx())) }
}

/** Разделитель. */
@Composable
fun RouteDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(LINE).background(LocalRouteColors.current.line))
}

/**
 * Плашка с сообщением: нет сети, длинный день.
 *
 * @param warn предупреждение, а не сведение
 * @param action подпись и действие справа, например «Повторить»
 */
@Composable
fun RouteBanner(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    warn: Boolean = false,
    action: Pair<String, () -> Unit>? = null,
) {
    val colors = LocalRouteColors.current
    val content = if (warn) colors.onWarn else colors.ink
    CompositionLocalProvider(LocalContentColor provides content) {
        Column(
            modifier.fillMaxWidth().background(if (warn) colors.warn else colors.soft, RouteShapes.Control)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = if (action != null && !isHugeText) Alignment.CenterVertically else Alignment.Top,
            ) {
                FirstLine(RouteText.t5) { RouteIcon(icon, null, size = 18.dp) }
                Text(text.withHardSpaces(), Modifier.weight(1f), style = RouteText.t5)
                if (action != null && !isHugeText) RouteTextButton(action.first, action.second)
            }
            if (action != null && isHugeText) RouteTextButton(action.first, action.second)
        }
    }
}
