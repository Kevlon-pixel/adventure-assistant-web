package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.PinnedBar
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteDivider
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.SectionTitle
import com.tripplanner.ui.kit.withHardSpaces

// Экраны настроек собраны из одних и тех же частей: подпись группы, карточка и строки
// в ней. Так профиль и панели выглядят одним целым, а важность действия видна по его виду:
// главная кнопка одна, переходы — строки со стрелкой, опасное действие — отдельно и красным.

/** Скругление карточек содержимого по всему приложению. */
internal val CardShape = RouteShapes.Card

/** Карточка содержимого: рамка на фоне экрана, без заливки и тени. */
@Composable
internal fun ContentCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.clip(CardShape).border(2.dp, LocalRouteColors.current.line, CardShape), content = content)
}

/** Группа настроек: подпись, необязательное пояснение и строки. */
@Composable
internal fun SettingsGroup(title: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title, hint = hint)
        // Строки стоят вровень с заголовком: рамки вокруг них нет.
        CompositionLocalProvider(LocalRowInset provides 0.dp) { Column(Modifier.fillMaxWidth(), content = content) }
    }
}

/** Поля строки по бокам: в карточке — от её рамки, в группе без рамки их нет. */
private val LocalRowInset = compositionLocalOf { 16.dp }

/**
 * Строка группы: значок, название, необязательная вторая строка и то, что справа.
 *
 * @param onClick null — строка не нажимается (например, в ней переключатель)
 * @param trailing что стоит справа; по умолчанию у нажимаемой строки — стрелка перехода
 * @param tint цвет значка
 */
@Composable
internal fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    tint: Color = LocalRouteColors.current.ink,
    subtitleColor: Color = LocalRouteColors.current.mut,
    trailing: (@Composable () -> Unit)? = if (onClick != null) {
        { RouteIcon(RouteIcons.Right, null) }
    } else {
        null
    },
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = LocalRowInset.current, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(icon, tint)
        Column(Modifier.weight(1f)) {
            RouteTitle(title, style = RouteText.t3, fit = true)
            subtitle?.let { Text(it.withHardSpaces(), style = RouteText.t5, color = subtitleColor) }
        }
        trailing?.invoke()
    }
}

/** Разделитель между строками группы. */
@Composable
internal fun RowDivider() {
    RouteDivider(Modifier.padding(horizontal = LocalRowInset.current))
}

/** Значок на плитке. */
@Composable
internal fun IconBadge(icon: ImageVector, tint: Color = LocalRouteColors.current.ink) {
    Box(
        modifier = Modifier.size(40.dp).background(LocalRouteColors.current.soft, RouteShapes.Control),
        contentAlignment = Alignment.Center,
    ) {
        RouteIcon(icon, null, tint = tint)
    }
}

/** Короткое сведение: мелкий значок и одно-два слова. */
@Composable
internal fun MetaPill(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val color = LocalRouteColors.current.mut
        RouteIcon(icon, null, size = 16.dp, tint = color)
        Text(text.withHardSpaces(), style = RouteText.t5, color = color)
    }
}

/** Закреплённая внизу экрана кнопка главного действия: видна при любой прокрутке. */
@Composable
internal fun PinnedActionBar(label: String, onClick: () -> Unit) {
    PinnedBar { RouteButton(label, onClick, Modifier.fillMaxWidth(), icon = RouteIcons.Plus) }
}
