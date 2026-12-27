package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tripplanner.ui.keepWordsWhole

/**
 * Фильтр. У выбранного перед подписью галочка, поэтому выбор виден и без цвета. Виден высотой от 36, а
 * места занимает на 8 больше, чтобы нажатия соседних рядов не перекрывались: ряды ставятся без промежутка.
 *
 * @param role [Role.Checkbox] — выбрать можно несколько, [Role.RadioButton] — один из ряда,
 * [Role.Button] — нажатие что-то делает
 * @param icon значок у невыбранного; у выбранного его место занимает галочка
 * @param swatch цвет города перед названием
 * @param flag код страны: флаг перед названием, у выбранного после галочки
 * @param trailing значок справа, например крестик у выбранной категории; с ним галочка не нужна
 */
@Composable
fun RouteChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.Checkbox,
    icon: ImageVector? = null,
    swatch: Color? = null,
    trailing: ImageVector? = null,
    enabled: Boolean = true,
    flag: String? = null,
) {
    val colors = LocalRouteColors.current
    val content = when {
        !enabled -> colors.mut
        selected -> colors.onAct
        else -> colors.ink
    }
    val fill = when {
        !selected -> Color.Transparent
        enabled -> colors.act
        else -> colors.soft
    }
    // Подсветка нажатия — цветом подписи: на залитом фильтре цвет текста экрана не виден.
    val press = ripple(color = content)
    val click = when (role) {
        Role.Checkbox -> Modifier.toggleable(selected, null, press, enabled, role) { onClick() }
        Role.Button -> Modifier.clickable(null, press, enabled = enabled, role = role, onClick = onClick)
        else -> Modifier.selectable(selected, null, press, enabled, role, onClick)
    }
    Row(
        modifier = modifier
            .ownWidthInScroll()
            .defaultMinSize(minWidth = MIN_TOUCH)
            .padding(vertical = 4.dp)
            .defaultMinSize(minHeight = 36.dp)
            .clip(RouteShapes.Chip)
            .background(fill)
            .border(2.dp, if (selected) fill else colors.line, RouteShapes.Chip)
            .then(click)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            selected && trailing == null -> RouteIcon(RouteIcons.Check, null, size = 18.dp, tint = content)
            !selected && icon != null -> RouteIcon(icon, null, size = 18.dp, tint = content)
            !selected && swatch != null -> Box(Modifier.size(10.dp).background(swatch, RoundedCornerShape(3.dp)))
        }
        CompositionLocalProvider(LocalContentColor provides content) { CountryFlag(flag, small = true) }
        val label = text.withHardSpaces()
        Text(
            label,
            Modifier.weight(1f, fill = false).keepWordsWhole(listOf(label), RouteText.t4Bold),
            style = RouteText.t4Bold,
            color = content,
        )
        trailing?.let { RouteIcon(it, null, size = 18.dp, tint = content) }
    }
}

/**
 * Вариант ответа: плитка со значком, название и пояснение. Один из нескольких, поэтому роль — переключатель.
 */
@Composable
fun RouteOption(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = LocalRouteColors.current
    val chosen = selected && enabled
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RouteShapes.Option)
            .border(if (chosen) 3.dp else 2.dp, if (chosen) colors.act else colors.line, RouteShapes.Option)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon?.let { IconTile(it, selected = chosen, muted = !enabled) }
        Column(Modifier.weight(1f)) {
            RouteTitle(title, style = RouteText.t3, color = if (enabled) colors.ink else colors.mut, fit = true)
            hint?.let { Text(it.withHardSpaces(), style = RouteText.t5, color = colors.mut) }
        }
        if (chosen) FirstLine(RouteText.t3) { RouteIcon(RouteIcons.Check, null, size = 20.dp) }
    }
}

/**
 * «Меньше» и «больше» вокруг значения. null — в эту сторону менять уже некуда, кнопка неактивна.
 *
 * @param compact значение стоит вплотную к кнопкам, а не растягивает их по краям строки
 */
@Composable
fun RouteStepper(
    text: String,
    lessLabel: String,
    moreLabel: String,
    onLess: (() -> Unit)?,
    onMore: (() -> Unit)?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    style: TextStyle = if (compact) RouteText.t4Bold else RouteText.t2,
) {
    StepperRow(lessLabel, moreLabel, onLess, onMore, modifier) {
        Text(
            text.withHardSpaces(),
            style = style,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .then(if (compact) Modifier.defaultMinSize(minWidth = 60.dp) else Modifier.weight(1f))
                .padding(horizontal = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** Кнопка видна размером 40, а занимает 44: без сдвига её край не совпал бы с краем текста вокруг. */
private val STEP_INSET = 2.dp

@Composable
internal fun StepperRow(
    lessLabel: String,
    moreLabel: String,
    onLess: (() -> Unit)?,
    onMore: (() -> Unit)?,
    modifier: Modifier = Modifier,
    value: @Composable RowScope.() -> Unit,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        RouteIconButton(
            RouteIcons.Minus, lessLabel, { onLess?.invoke() }, Modifier.offset(x = -STEP_INSET),
            IconButtonKind.Main, onLess != null, badge = null, visible = 40.dp,
        )
        value()
        RouteIconButton(
            RouteIcons.Plus, moreLabel, { onMore?.invoke() }, Modifier.offset(x = STEP_INSET),
            IconButtonKind.Main, onMore != null, badge = null, visible = 40.dp,
        )
    }
}

/** Рисунок переключателя. Нажимается вся строка — [RouteSwitchRow]; отдельно нужен редко. */
@Composable
fun RouteSwitch(checked: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = LocalRouteColors.current
    val on = checked && enabled
    Box(
        modifier = modifier
            .size(48.dp, 28.dp)
            .background(if (on) colors.act else Color.Transparent, RouteShapes.Chip)
            .border(2.dp, if (on) colors.act else if (enabled) colors.mut else colors.line, RouteShapes.Chip),
    ) {
        Box(
            Modifier
                .offset(if (checked) 25.dp else 5.dp, 5.dp)
                .size(18.dp)
                .background(if (on) colors.onAct else if (enabled) colors.mut else colors.line, RouteShapes.Mark),
        )
    }
}

/** Строка-настройка с переключателем: нажимается целиком. */
@Composable
fun RouteSwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    divider: Boolean = true,
) {
    RouteRow(
        title = title,
        modifier = modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        subtitle = subtitle,
        icon = icon,
        tile = true,
        enabled = enabled,
        divider = divider,
        trailing = { RouteSwitch(checked, enabled = enabled) },
    )
}

/** Рисунок флажка. Нажимается вся строка — [RouteCheckRow]. */
@Composable
fun RouteCheck(checked: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = LocalRouteColors.current
    val fill = when {
        !checked -> Color.Transparent
        enabled -> colors.act
        else -> colors.soft
    }
    Box(
        modifier = modifier
            .size(22.dp)
            .background(fill, RouteShapes.Mark)
            .border(2.dp, if (checked) fill else if (enabled) colors.mut else colors.line, RouteShapes.Mark),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            RouteIcon(RouteIcons.Check, null, size = 16.dp, tint = if (enabled) colors.onAct else colors.mut)
        }
    }
}

/** Флажок с подписью: нажимается вся строка. */
@Composable
fun RouteCheckRow(
    text: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Флажок стоит на первой строке подписи, а не посередине всех.
        FirstLine(RouteText.t4) { RouteCheck(checked, enabled = enabled) }
        Text(
            text.withHardSpaces(),
            style = RouteText.t4,
            color = if (enabled) Color.Unspecified else LocalRouteColors.current.mut,
        )
    }
}
