package com.tripplanner.ui.kit

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Роли темы «Маршрут». Экраны берут цвета отсюда: `LocalRouteColors.current.ink`.
 *
 * @property bg фон экрана, меню, выбранной вкладки
 * @property dialog фон окон и шторок
 * @property soft поле поиска, плитка значка, плашка, скелетон, неактивная кнопка
 * @property ink основной текст и значки
 * @property mut второстепенный текст, рамка поля ввода
 * @property line разделители и рамки
 * @property act главная кнопка и выбор
 * @property bad удаление и ошибка
 * @property warn предупреждение о длинном дне
 * @property shade затемнение под окном
 * @property cities палитра городов, номер — из [citySlot] или [tripSlots]
 * @property noCity «Все города» и место без города
 */
@Immutable
data class RouteColors(
    val dark: Boolean,
    val bg: Color,
    val dialog: Color,
    val soft: Color,
    val ink: Color,
    val mut: Color,
    val line: Color,
    val act: Color,
    val onAct: Color,
    val bad: Color,
    val onBad: Color,
    val warn: Color,
    val onWarn: Color,
    val shade: Color,
    val cities: List<CityColors>,
    val noCity: CityColors,
)

private val Navy = Color(0xFF10265C)
private val Night = Color(0xFF0F2254)
private val NightSoft = Color(0xFF1B3373)
private val Shade = Color(0xFF08132F).copy(alpha = 0.62f)

/** Цвет города светлой темы: линия и указатель одного цвета. */
private fun lightCity(color: Long, on: Color = Color.White) = Color(color).let { CityColors(it, on, it, on) }

private fun darkCity(line: Long, sign: Long, onSign: Color = Color.White) =
    CityColors(Color(line), Night, Color(sign), onSign)

/** Светлые цвета. Метки карты берут их в обеих темах: сама карта от темы не зависит. */
internal val LightRoute = RouteColors(
    dark = false,
    bg = Color.White,
    dialog = Color.White,
    soft = Color(0xFFEDF2FA),
    ink = Navy,
    mut = Color(0xFF4A5B88),
    line = Color(0xFFC9D4E9),
    act = Navy,
    onAct = Color.White,
    bad = Color(0xFFB3181C),
    onBad = Color.White,
    warn = Color(0xFFFFE3CC),
    onWarn = Color(0xFF6B2A00),
    shade = Shade,
    cities = listOf(
        lightCity(0xFFCF2E1F),
        lightCity(0xFFB0246C),
        lightCity(0xFF6A3FB5),
        lightCity(0xFF1B62C4),
        lightCity(0xFF00756A),
        lightCity(0xFF3E7414),
        lightCity(0xFFFFB81C, on = Navy),
        lightCity(0xFF8F4A12),
    ),
    noCity = CityColors(Navy, Color.White, Navy, Color.White),
)

private val DarkRoute = RouteColors(
    dark = true,
    bg = Night,
    dialog = NightSoft,
    soft = NightSoft,
    ink = Color.White,
    mut = Color(0xFFBAC7E8),
    line = Color(0xFF40569A),
    act = Color.White,
    onAct = Night,
    bad = Color(0xFFFFB4A8),
    onBad = Night,
    warn = Color(0xFF5C3014),
    onWarn = Color(0xFFFFDCC2),
    shade = Shade,
    cities = listOf(
        darkCity(0xFFFF816B, 0xFFCB3426),
        darkCity(0xFFFF8FC0, 0xFFBE2F7A),
        darkCity(0xFFC3A8FF, 0xFF7A50CC),
        darkCity(0xFF8FBDFF, 0xFF2268CB),
        darkCity(0xFF5FD0BF, 0xFF007A6E),
        darkCity(0xFFA5D66B, 0xFF437A17),
        darkCity(0xFFFFC640, 0xFFFFC640, onSign = Night),
        darkCity(0xFFF0A868, 0xFF99521A),
    ),
    // Заливка чуть светлее фона, и линия такого же цвета на нём не видна: она белая.
    noCity = CityColors(line = Color.White, onLine = Night, sign = NightSoft, onSign = Color.White),
)

/** Цвета темы «Маршрут». Внутри окна и шторки — уже с их рамками и фоном. */
val LocalRouteColors = staticCompositionLocalOf { LightRoute }

/** Все роли схемы Material: пропущенная дала бы стандартный сиреневый. */
private fun RouteColors.scheme(): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = act,
        onPrimary = onAct,
        primaryContainer = soft,
        onPrimaryContainer = ink,
        inversePrimary = onAct,
        secondary = act,
        onSecondary = onAct,
        secondaryContainer = soft,
        onSecondaryContainer = ink,
        tertiary = act,
        onTertiary = onAct,
        tertiaryContainer = soft,
        onTertiaryContainer = ink,
        background = bg,
        onBackground = ink,
        surface = bg,
        onSurface = ink,
        surfaceVariant = soft,
        onSurfaceVariant = mut,
        surfaceTint = Color.Transparent,
        inverseSurface = ink,
        inverseOnSurface = bg,
        error = bad,
        onError = onBad,
        errorContainer = warn,
        onErrorContainer = onWarn,
        outline = mut,
        outlineVariant = line,
        scrim = shade.copy(alpha = 1f),
        surfaceBright = bg,
        surfaceDim = soft,
        // Меню, окна и карточки Material: до перевода экранов лежат на цвете окна.
        surfaceContainerLowest = bg,
        surfaceContainerLow = dialog,
        surfaceContainer = dialog,
        surfaceContainerHigh = dialog,
        surfaceContainerHighest = soft,
        primaryFixed = act,
        primaryFixedDim = act,
        onPrimaryFixed = onAct,
        onPrimaryFixedVariant = onAct,
        secondaryFixed = act,
        secondaryFixedDim = act,
        onSecondaryFixed = onAct,
        onSecondaryFixedVariant = onAct,
        tertiaryFixed = act,
        tertiaryFixedDim = act,
        onTertiaryFixed = onAct,
        onTertiaryFixedVariant = onAct,
    )
}

/** Скругления по назначению: 6 — флажок и скелетон, 8 — пункт меню, 12 — кнопка, 16 — указатель, 20 — окно. */
object RouteShapes {
    val Mark = RoundedCornerShape(6.dp)
    val MenuItem = RoundedCornerShape(8.dp)
    val Chip = RoundedCornerShape(10.dp)
    val Control = RoundedCornerShape(12.dp)
    val Option = RoundedCornerShape(14.dp)
    val Card = RoundedCornerShape(16.dp)
    val Dialog = RoundedCornerShape(20.dp)
    val Sheet = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
}

private val MaterialShapes = Shapes(
    extraSmall = RouteShapes.Mark,
    small = RouteShapes.MenuItem,
    medium = RouteShapes.Control,
    large = RouteShapes.Card,
    extraLarge = RouteShapes.Dialog,
)

/** Тема приложения: цвета, шрифт, формы, нажатие, выделение текста и значки системных полос. */
@Composable
fun RouteTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) DarkRoute else LightRoute
    ProvideRouteColors(colors) {
        SystemBars(dark, content)
    }
}

/** То же оформление с другими цветами: внутри окна фон, рамки и неактивные кнопки свои. */
@Composable
internal fun ProvideRouteColors(colors: RouteColors, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors.scheme(), typography = routeTypography(), shapes = MaterialShapes) {
        CompositionLocalProvider(
            LocalRouteColors provides colors,
            // С клавиатуры выбранное видно по обводке, а не по едва заметному оттенку.
            LocalRippleThemeConfiguration provides RippleDefaults.InsetFocusRingRippleThemeConfiguration,
            LocalTextSelectionColors provides TextSelectionColors(colors.act, colors.act.copy(alpha = 0.3f)),
            // Область нажатия — 44: с обычными 48 значки сдвинулись бы с оси.
            LocalMinimumInteractiveComponentSize provides MIN_TOUCH,
            content = content,
        )
    }
}

/** Цвета на поднятой поверхности: в тёмной теме рамки светлее, а неактивное не сливается с окном. */
internal fun RouteColors.onDialog(): RouteColors =
    if (dark) copy(bg = dialog, line = Color(0xFF6F84C4), soft = Color(0xFF2A4080)) else this

/** Наименьшая область нажатия. */
internal val MIN_TOUCH = 44.dp
