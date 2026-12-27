package com.tripplanner.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.tripplanner.res.Res
import com.tripplanner.res.action_back
import com.tripplanner.ui.keepWordsWhole
import org.jetbrains.compose.resources.stringResource

/** Цвета указателя, на котором лежит содержимое; null — обычный фон. */
internal val LocalSign = staticCompositionLocalOf<CityColors?> { null }

/** Содержимое на цветном указателе: текст, значки и поле поиска подстраиваются под его цвет. */
@Composable
fun OnSign(colors: CityColors, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSign provides colors, LocalContentColor provides colors.onSign, content = content)
}

/**
 * Шапка экрана. При прокрутке не меняется; под системной строкой — её же цвет.
 *
 * С [onBack] это вложенный экран: стрелка и заголовок T2. Без него — раздел главного экрана: заголовок T1,
 * а [actions] при крупном шрифте уходят на следующую строку.
 *
 * @param sign цвета города; null — фон темы
 * @param flag код страны: флаг после заголовка; без кода нет и отступа
 * @param below что ещё лежит в шапке: поиск, вкладки
 */
@Composable
fun RouteHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    sign: CityColors? = null,
    flag: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    below: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = LocalRouteColors.current
    val content = sign?.onSign ?: colors.ink
    StatusBarIcons(light = content.luminance() > 0.5f)
    CompositionLocalProvider(LocalSign provides sign, LocalContentColor provides content) {
        Column(
            // Шапка лежит поверх экрана: выбранная вкладка заходит на него, см. [RouteTabs].
            modifier.zIndex(1f).fillMaxWidth().background(sign?.sign ?: colors.bg).statusBarsPadding().sideInsets(),
        ) {
            if (onBack == null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenPadding, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.padding(end = 8.dp)) {
                        HeaderTitle(title, RouteText.t1, flag)
                        subtitle?.let { Text(it, style = RouteText.t4Bold) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, content = actions)
                }
            } else {
                // Середина первой строки заголовка — на оси кнопок при любом размере шрифта.
                val lineHeight = with(LocalDensity.current) { RouteText.t2.lineHeight.toDp() }
                val top = ((MIN_TOUCH - lineHeight) / 2).coerceAtLeast(0.dp)
                Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).padding(horizontal = 4.dp)) {
                    RouteIconButton(RouteIcons.Back, stringResource(Res.string.action_back), onBack)
                    Column(Modifier.weight(1f).padding(start = 4.dp, top = top, end = 4.dp, bottom = 6.dp)) {
                        HeaderTitle(title, RouteText.t2, flag)
                        subtitle?.let { Text(it, style = RouteText.t4Bold) }
                    }
                    actions()
                }
            }
            below()
        }
    }
}

@Composable
private fun HeaderTitle(title: String, style: TextStyle, flag: String?) {
    Row {
        RouteTitle(title, Modifier.weight(1f, fill = false).semantics { heading() }, style, fit = true)
        FirstLine(style) { CountryFlag(flag, Modifier.padding(start = 14.dp)) }
    }
}

/** Вырез и боковая панель на повёрнутом телефоне. */
@Composable
private fun Modifier.sideInsets(): Modifier =
    windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal))

/** Подзаголовок внутри экрана: «Сведения», «Интересы». */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, hint: String? = null) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RouteTitle(text, Modifier.semantics { heading() }, RouteText.t2, fit = true)
        hint?.let { Text(it.withHardSpaces(), style = RouteText.t5, color = LocalRouteColors.current.mut) }
    }
}

/**
 * Вкладки экрана на цветной шапке: выбранная того же цвета, что и содержимое под ней. Не помещаются в
 * ширину — прокручиваются.
 */
@Composable
fun RouteTabs(titles: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalRouteColors.current
    val shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
    val side = if (isNarrowScreen) 8.dp else 12.dp
    Layout(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).selectableGroup(),
        content = {
            titles.forEachIndexed { index, title ->
                val chosen = index == selected
                val visible = remember { BringIntoViewRequester() }
                LaunchedEffect(chosen) { if (chosen) visible.bringIntoView() }
                Box(
                    modifier = Modifier
                        .bringIntoViewRequester(visible)
                        .drawBehind {
                            if (!chosen) return@drawBehind
                            // Вкладка заходит на то, что под шапкой: иначе при дробной плотности экрана между
                            // ними видна полоска цвета шапки.
                            val size = Size(size.width, size.height + TAB_OVERLAP.toPx())
                            drawOutline(shape.createOutline(size, layoutDirection, this), colors.bg)
                        }
                        .clip(shape)
                        .selectable(chosen, role = Role.Tab) { onSelect(index) }
                        .defaultMinSize(minHeight = 40.dp)
                        .padding(horizontal = side),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        title,
                        style = RouteText.t4Bold,
                        color = if (chosen) colors.ink else LocalContentColor.current,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        // Лишняя ширина делится поровну; если её не хватает, вкладки остаются своей ширины и прокручиваются.
        val widths = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val spare = (constraints.minWidth - widths.sum()).coerceAtLeast(0) / widths.size.coerceAtLeast(1)
        val height = measurables.maxOfOrNull { it.minIntrinsicHeight(Constraints.Infinity) } ?: 0
        val tabs = measurables.mapIndexed { i, tab -> tab.measure(Constraints.fixed(widths[i] + spare, height)) }
        layout(tabs.sumOf { it.width }.coerceAtLeast(constraints.minWidth), height) {
            var x = 0
            for (tab in tabs) {
                tab.placeRelative(x, 0)
                x += tab.width
            }
        }
    }
}

private val TAB_OVERLAP = 2.dp

/** Узкий экран, до 340: вкладки и подписи теснее, часть кнопок остаётся одним значком. */
val isNarrowScreen: Boolean
    @Composable get() = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } < NARROW_SCREEN

/** Раздел нижнего меню. */
data class NavItem(val title: String, val icon: ImageVector)

/** Нижнее меню: у выбранного раздела значок на залитой плашке. */
@Composable
fun RouteNavBar(items: List<NavItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalRouteColors.current
    val titles = remember(items) { items.map { it.title } }
    Row(
        modifier
            .fillMaxWidth()
            .background(colors.bg)
            .topLine()
            .windowInsetsPadding(
                WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            )
            .padding(start = 4.dp, end = 4.dp, top = 4.dp)
            .selectableGroup(),
    ) {
        items.forEachIndexed { index, item ->
            val chosen = index == selected
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RouteShapes.MenuItem)
                    .selectable(chosen, role = Role.Tab) { onSelect(index) }
                    .defaultMinSize(minHeight = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(
                    Modifier.size(48.dp, 28.dp).background(if (chosen) colors.act else Color.Transparent, RouteShapes.MenuItem),
                    contentAlignment = Alignment.Center,
                ) {
                    RouteIcon(item.icon, null, size = 22.dp, tint = if (chosen) colors.onAct else colors.mut)
                }
                LimitedFontScale(MAX_FIXED_SCALE) {
                    Text(
                        item.title,
                        // Подписи одного размера: уменьшаются все, если тесно хотя бы одной.
                        Modifier.keepWordsWhole(titles, RouteText.t5Bold),
                        style = RouteText.t5Bold,
                        color = if (chosen) colors.ink else colors.mut,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Закреплённая внизу полоса: главное действие экрана видно при любой прокрутке. */
@Composable
fun PinnedBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .background(LocalRouteColors.current.bg)
            .topLine()
            .windowInsetsPadding(
                WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            )
            .padding(horizontal = ScreenPadding, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
