package com.tripplanner.ui.kit

import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Толщина контура значка и толщина для мелкого: в 16 dp обычный контур выглядел бы тоньше текста рядом. */
private const val STROKE = 2.2f
private const val SMALL_STROKE = 2.6f

/** Мельче этого размера значок рисуется утолщённым контуром. */
private val SMALL_SIZE = 20.dp

/** Мелкие варианты значков по имени обычного. */
private val smallVariants = mutableMapOf<String, Lazy<ImageVector>>()

private fun outline(name: String, path: String, stroke: Float): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(path).toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = stroke,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()

private fun glyph(name: String, path: String, stroke: Float = STROKE): Lazy<ImageVector> {
    smallVariants[name] = lazy { outline("$name.small", path, maxOf(stroke, SMALL_STROKE)) }
    return lazy { outline(name, path, stroke) }
}

/**
 * Значок размером [size]. Для мелкого сам берёт утолщённый вариант, поэтому лучше обычного `Icon`.
 *
 * @param label что значок говорит экранному диктору; null — рядом есть подпись
 */
@Composable
fun RouteIcon(
    icon: ImageVector,
    label: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
) {
    val shown = if (size < SMALL_SIZE) smallVariants[icon.name]?.value ?: icon else icon
    Icon(shown, contentDescription = label, modifier = modifier.size(size), tint = tint)
}

/** Значки приложения: сетка 24, контур одной толщины, круглые концы, без заливки. */
object RouteIcons {
    /** Весь мир. */
    val Globe: ImageVector by glyph(
        "Globe",
        "M12 3 a9 9 0 1 0 0 18 9 9 0 0 0 0 -18 z M3 12 h18 M12 3 c5 5.5 5 12.5 0 18 M12 3 c-5 5.5 -5 " +
            "12.5 0 18",
    )
    /** Ссылка. */
    val Link: ImageVector by glyph(
        "Link",
        "M10 14 a4 4 0 0 0 5.7 0 l3 -3 a4 4 0 0 0 -5.7 -5.7 l-1 1 M14 10 a4 4 0 0 0 -5.7 0 l-3 3 a4 4 0 " +
            "0 0 5.7 5.7 l1 -1",
    )
    /** Сведения. */
    val Info: ImageVector by glyph("Info", "M12 3 a9 9 0 1 0 0 18 9 9 0 0 0 0 -18 z M12 11 v5.5 M12 7.5 h0.01")
    val Up: ImageVector by glyph("Up", "M5 15 l7 -7 7 7")
    val Minus: ImageVector by glyph("Minus", "M5 12 h14")
    val Calendar: ImageVector by glyph("Calendar", "M4 6 h16 v14 H4 z M4 10.5 h16 M8 3 v5 M16 3 v5")
    /** Точка на карте. */
    val Pin: ImageVector by glyph(
        "Pin",
        "M12 21.5 c-4.5 -5 -7 -8.3 -7 -11.5 a7 7 0 1 1 14 0 c0 3.2 -2.5 6.5 -7 11.5 z M12 12.5 a2.5 2.5 " +
            "0 1 0 0 -5 2.5 2.5 0 0 0 0 5 z",
    )
    val Help: ImageVector by glyph(
        "Help",
        "M12 3 a9 9 0 1 0 0 18 9 9 0 0 0 0 -18 z M9.5 9.5 a2.5 2.5 0 1 1 3.5 2.3 c-0.7 0.3 -1 0.9 -1 " +
            "1.7 M12 16.8 h0.01",
    )
    /** Подобрать места. */
    val Spark: ImageVector by glyph(
        "Spark",
        "M10 4 l1.8 5.2 L17 11 l-5.2 1.8 L10 18 l-1.8 -5.2 L3 11 l5.2 -1.8 z M18.5 15 v5 M16 17.5 h5",
    )
    /** Добавлю сам. */
    val Hand: ImageVector by glyph("Hand", "M4 20 l1 -4.5 L16 4.5 l3.5 3.5 -11 11 z M13.5 7 l3.5 3.5")
    val Edit: ImageVector by glyph("Edit", "M4 20 l1 -4.5 L16 4.5 l3.5 3.5 -11 11 z M13.5 7 l3.5 3.5")
    val Car: ImageVector by glyph(
        "Car",
        "M4 17 v-4.5 l2 -6 h12 l2 6 V17 z M4 12.5 h16 M7.5 17 v2.5 M16.5 17 v2.5 M7.5 14.8 h0.01 M16.5 " +
            "14.8 h0.01",
    )
    val PaceRelaxed: ImageVector by glyph("PaceRelaxed", "M5 18 V9 M12 18 v-3 M19 18 v-3")
    val PaceNormal: ImageVector by glyph("PaceNormal", "M5 18 V9 M12 18 V9 M19 18 v-3")
    val PaceIntense: ImageVector by glyph("PaceIntense", "M5 18 V9 M12 18 V9 M19 18 V9")
    val Bell: ImageVector by glyph("Bell", "M6 17 V11 a6 6 0 0 1 12 0 v6 l1.5 1.5 h-15 z M10.5 21 h3")
    /** Нет сети. */
    val Offline: ImageVector by glyph(
        "Offline",
        "M7 18.5 h10 a4 4 0 0 0 0.5 -8 A6 6 0 0 0 6.3 9.5 4.6 4.6 0 0 0 7 18.5 z M4 4 l16 17",
    )
    val Warning: ImageVector by glyph("Warning", "M12 4 L2.5 20 h19 z M12 10 v4.5 M12 17.3 h0.01")
    val Delete: ImageVector by glyph("Delete", "M4 7 h16 M9 7 V4 h6 v3 M6.5 7 l1 13 h9 l1 -13 M10 11 v5 M14 11 v5")
    val Hourglass: ImageVector by glyph(
        "Hourglass",
        "M7 3 h10 M7 21 h10 M8 3 c0 5 8 5 8 9 s-8 4 -8 9 M16 3 c0 5 -8 5 -8 9 s8 4 8 9",
    )
    val Architecture: ImageVector by glyph(
        "Architecture",
        "M4 21 V8 l8 -5 8 5 v13 M9 21 v-6 h6 v6 M9 10.5 h0.01 M15 10.5 h0.01",
    )
    val Monument: ImageVector by glyph("Monument", "M9 21 l1 -14 2 -4 2 4 1 14 z M5 21 h14")
    val History: ImageVector by glyph(
        "History",
        "M4.5 9 A8.5 8.5 0 1 1 12 20.5 8.5 8.5 0 0 1 4 15 M4 4 v5 h5 M12 8 v4.5 l3 2",
    )
    val Art: ImageVector by glyph(
        "Art",
        "M12 3.5 a8.5 8.5 0 1 0 0 17 c1.5 0 2 -1 1.5 -2.2 -0.6 -1.5 0.3 -2.8 2 -2.8 h2.5 c1.7 0 2.5 " +
            "-1.2 2.5 -3 0 -5 -3.8 -9 -8.5 -9 z M8 11 h0.01 M11 7.5 h0.01 M15.5 8.5 h0.01",
    )
    val Fun: ImageVector by glyph(
        "Fun",
        "M4 8 h16 v3 a1.8 1.8 0 0 0 0 3.5 V18 H4 v-3.5 A1.8 1.8 0 0 0 4 11 z M14 8 v10",
    )
    val Nature: ImageVector by glyph("Nature", "M2.5 19.5 L9 8 l4 7 M11 19.5 l5 -8.5 5.5 8.5 z M2.5 19.5 h19")
    val Beach: ImageVector by glyph(
        "Beach",
        "M4 12 a8 8 0 0 1 16 0 z M12 12 v7 M12 3 v1 M3 20.5 c2 0 2.5 -1 4.5 -1 s2.5 1 4.5 1 2.5 -1 4.5 " +
            "-1 2.5 1 4.5 1",
    )
    val Back: ImageVector by glyph("Back", "M20 12 H5 M11 5 l-7 7 7 7")
    val Plus: ImageVector by glyph("Plus", "M12 5 v14 M5 12 h14")
    val Close: ImageVector by glyph("Close", "M6 6 l12 12 M18 6 L6 18")
    val Down: ImageVector by glyph("Down", "M5 9 l7 7 7 -7")
    val Right: ImageVector by glyph("Right", "M9 5 l7 7 -7 7")
    val Left: ImageVector by glyph("Left", "M15 5 l-7 7 7 7")
    val Check: ImageVector by glyph("Check", "M4 12.5 l5.5 5.5 L20 7")
    val Search: ImageVector by glyph("Search", "M10.5 4 a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0 -13 z M15.5 15.5 L21 21")
    val More: ImageVector by glyph("More", "M12 5 h0.01 M12 12 h0.01 M12 19 h0.01", 4f)
    val Filter: ImageVector by glyph("Filter", "M3 6 h18 M7 12 h10 M10.5 18 h3")
    val Swap: ImageVector by glyph("Swap", "M8 20 V5 M4 9 l4 -4 4 4 M16 4 v15 M12 15 l4 4 4 -4")
    val Heart: ImageVector by glyph(
        "Heart",
        "M12 20.5 C5 15 3 12 3 8.8 3 6 5 4 7.5 4 c2 0 3.5 1 4.5 3 1 -2 2.5 -3 4.5 -3 C19 4 21 6 21 8.8 " +
            "c0 3.2 -2 6.2 -9 11.7 z",
    )
    val Trips: ImageVector by glyph(
        "Trips",
        "M6 20.5 V9 M18 15 V3.5 M6 9 a3 3 0 1 0 0 -6 3 3 0 0 0 0 6 z M18 21 a3 3 0 1 0 0 -6 3 3 0 0 0 0 " +
            "6 z M6 14 c0 2 1 3 3 3 h1 c2 0 2 -1 2 -3 v-4 c0 -2 1 -3 3 -3 h3",
    )
    val Catalog: ImageVector by glyph(
        "Catalog",
        "M12 3 v18 M4 5 h13 l3 2.75 L17 10.5 H4 z M20 13 H8 l-3 2.5 L8 18 h12 z",
    )
    val Map: ImageVector by glyph(
        "Map",
        "M3 6 l6 -2.5 6 2.5 6 -2.5 V18 l-6 2.5 L9 18 l-6 2.5 z M9 3.5 V18 M15 6 v14.5",
    )
    val User: ImageVector by glyph(
        "User",
        "M12 11.5 a4 4 0 1 0 0 -8 4 4 0 0 0 0 8 z M4 21 c0 -4.5 3 -7 8 -7 s8 2.5 8 7",
    )
    /** Храм любой веры: купол, шпиль и арка входа без религиозных символов. */
    val Temple: ImageVector by glyph(
        "Temple",
        "M3 21 h18 M5 21 v-8.5 h14 V21 M7 12.5 a5 5 0 0 1 10 0 M12 7.5 v-4 M9 21 v-2 a3 3 0 0 1 6 0 v2",
    )
    val Viewpoint: ImageVector by glyph(
        "Viewpoint",
        "M12 2 v3 M9.5 9 h5 L17 21 M9.5 9 L7 21 M9 5 h6 v4 H9 z M8.5 15 h7",
    )
    val Museum: ImageVector by glyph(
        "Museum",
        "M3 9 l9 -5.5 L21 9 z M5.5 9 v9 M10 9 v9 M14 9 v9 M18.5 9 v9 M3 20.5 h18",
    )
    val Park: ImageVector by glyph(
        "Park",
        "M12 21 v-7 M12 3 a5.5 5.5 0 0 0 -5 8 3.5 3.5 0 0 0 1.5 5.5 h7 A3.5 3.5 0 0 0 17 11 a5.5 5.5 0 " +
            "0 0 -5 -8 z",
    )
    val Castle: ImageVector by glyph(
        "Castle",
        "M4 21 V9 h3 v3 h3 V9 h4 v3 h3 V9 h3 v12 z M12 9 V3 l5 2 -5 2 M10 21 v-4 h4 v4",
    )
    val Sight: ImageVector by glyph(
        "Sight",
        "M12 3 l2.7 5.8 6.3 0.7 -4.7 4.3 1.3 6.2 -5.6 -3.2 L6.4 20 l1.3 -6.2 L3 9.5 l6.3 -0.7 z",
    )
    val All: ImageVector by glyph("All", "M4 4 h6 v6 H4 z M14 4 h6 v6 h-6 z M4 14 h6 v6 H4 z M14 14 h6 v6 h-6 z")
    val Archive: ImageVector by glyph("Archive", "M3.5 4.5 h17 v4 h-17 z M5 8.5 V20 h14 V8.5 M10 12.5 h4")
    val Hotel: ImageVector by glyph(
        "Hotel",
        "M3 19 V6 M3 16 h18 v3 M21 16 v-3 c0 -2 -1 -3 -3 -3 h-8 v6 M6.5 12.5 h0.01",
    )
    val Clock: ImageVector by glyph("Clock", "M12 3.5 a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0 -17 z M12 7.5 V12 l3 2")
    val Walk: ImageVector by glyph(
        "Walk",
        "M13 4.5 h0.01 M9 21 l2.5 -6 -2 -3 1.5 -5 3.5 2 2.5 2 M11.5 15 l3 6 M8 11 l3 -4",
    )
    val Download: ImageVector by glyph("Download", "M12 4 v11 M7 10.5 l5 5 5 -5 M4 20 h16")
    val Photo: ImageVector by glyph(
        "Photo",
        "M4 5 h16 v14 H4 z M4 16 l4.5 -5 4 4.5 M11.5 14.3 l3 -3.3 5.5 6 M15.5 8.8 h0.01",
    )
    val Camera: ImageVector by glyph(
        "Camera",
        "M3 8 h4 l2 -3 h6 l2 3 h4 v11 H3 z M12 16.5 a3.5 3.5 0 1 0 0 -7 3.5 3.5 0 0 0 0 7 z",
    )
    val Call: ImageVector by glyph(
        "Call",
        "M5 4 h4 l1.8 4.8 -2.3 1.7 a11 11 0 0 0 5 5 l1.7 -2.3 L20 15 v4 a1.5 1.5 0 0 1 -1.5 1.5 A15 15 " +
            "0 0 1 3.5 5.5 1.5 1.5 0 0 1 5 4 z",
    )
    val Refresh: ImageVector by glyph("Refresh", "M19.5 12 a7.5 7.5 0 1 1 -2.3 -5.4 L20 9.3 M20 4 v5.3 h-5.3")
    val Exit: ImageVector by glyph("Exit", "M10 4 H5 v16 h5 M10 12 h10 M16 8 l4 4 -4 4")
    val Settings: ImageVector by glyph(
        "Settings",
        "M4 7 h8 M18 7 h2 M15 4.5 a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0 -5 z M4 17 h2 M12 17 h8 M9 14.5 " +
            "a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0 -5 z",
    )
    val Send: ImageVector by glyph("Send", "M12 20 V5 M6 11 l6 -6 6 6")
}
