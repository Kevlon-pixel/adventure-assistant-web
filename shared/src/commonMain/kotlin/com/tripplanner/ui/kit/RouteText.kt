package com.tripplanner.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.tripplanner.res.Res
import com.tripplanner.res.overpass_black
import com.tripplanner.res.overpass_bold
import com.tripplanner.res.overpass_regular
import org.jetbrains.compose.resources.Font
import kotlin.math.ceil

/** Запас сверху и снизу строки, который Android добавляет сам: с ним текст стоял бы не по центру. */
internal expect val noFontPadding: PlatformTextStyle?

/**
 * Шкала текста «Маршрута»: шесть размеров, других в приложении нет.
 *
 * T1 — заголовок раздела, поездка, место; T2 — время, заголовок окна и вложенного экрана;
 * T3 — название в списке ([t3Number] — номер и число); T4 — текст, [t4Bold] — кнопка, вкладка, поле,
 * [t4Number] — номер в маленьком круге;
 * T5 — подписи и сведения, [t5Bold] — длительность; T6 — источники и лицензии.
 */
object RouteText {
    val t1: TextStyle @Composable get() = MaterialTheme.typography.headlineLarge
    val t2: TextStyle @Composable get() = MaterialTheme.typography.titleLarge
    val t3: TextStyle @Composable get() = MaterialTheme.typography.titleMedium
    val t3Number: TextStyle @Composable get() = t3.copy(fontWeight = FontWeight.Black)
    val t4: TextStyle @Composable get() = MaterialTheme.typography.bodyLarge
    val t4Bold: TextStyle @Composable get() = MaterialTheme.typography.labelLarge
    val t4Number: TextStyle @Composable get() = t4.copy(fontWeight = FontWeight.Black)
    val t5: TextStyle @Composable get() = MaterialTheme.typography.bodyMedium
    val t5Bold: TextStyle @Composable get() = MaterialTheme.typography.labelMedium
    val t6: TextStyle @Composable get() = MaterialTheme.typography.bodySmall
    val t6Bold: TextStyle @Composable get() = MaterialTheme.typography.labelSmall

    /** Время: T2 без сближения знаков, поэтому двоеточия в столбце стоят на одной оси. */
    val time: TextStyle @Composable get() = t2.copy(fontFeatureSettings = "tnum, kern 0")
}

/** Все 15 стилей Material: пропущенный показал бы стандартный шрифт. */
@Composable
internal fun routeTypography(): Typography {
    val family = FontFamily(
        Font(Res.font.overpass_regular, FontWeight.Normal),
        Font(Res.font.overpass_bold, FontWeight.Bold),
        Font(Res.font.overpass_black, FontWeight.Black),
    )
    val density = LocalDensity.current
    return remember(family, density) {
        fun style(size: Int, line: Int, weight: FontWeight, spacing: TextUnit = 0.sp, max: Dp = Dp.Unspecified): TextStyle {
            val factor = density.shrinkTo(size.sp, max)
            return TextStyle(
                fontFamily = family,
                fontWeight = weight,
                fontSize = size.sp * factor,
                lineHeight = line.sp * factor,
                letterSpacing = spacing,
                fontFeatureSettings = "tnum",
                platformStyle = noFontPadding,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                localeList = LocaleList("ru"),
            )
        }
        val t1 = style(28, 32, FontWeight.Black, (-0.02).em, max = 40.dp)
        val t2 = style(20, 24, FontWeight.Black, max = 30.dp)
        val t3 = style(16, 22, FontWeight.Bold)
        val t4 = style(15, 20, FontWeight.Normal)
        val t5 = style(13, 18, FontWeight.Normal)
        val t6 = style(12, 16, FontWeight.Normal)
        Typography(
            displayLarge = t1,
            displayMedium = t1,
            displaySmall = t1,
            headlineLarge = t1,
            headlineMedium = t1,
            headlineSmall = t2,
            titleLarge = t2,
            titleMedium = t3,
            titleSmall = t4.copy(fontWeight = FontWeight.Bold),
            bodyLarge = t4,
            bodyMedium = t5,
            bodySmall = t6,
            labelLarge = t4.copy(fontWeight = FontWeight.Bold),
            labelMedium = t5.copy(fontWeight = FontWeight.Bold),
            labelSmall = t6.copy(fontWeight = FontWeight.Bold),
        )
    }
}

/** Во сколько раз уменьшить [size], чтобы на экране он был не больше [max]: до Android 14 шрифт растёт без меры. */
private fun Density.shrinkTo(size: TextUnit, max: Dp): Float {
    if (max == Dp.Unspecified) return 1f
    val shown = size.toDp()
    return if (shown <= max) 1f else max / shown
}

/** С этого размера кнопка в тесной полосе остаётся одним значком, а колонка времени шире. */
const val LARGE_TEXT = 1.15f

/** С этого размера то, что стояло в ряд, встаёт друг под друга. */
const val HUGE_TEXT = 1.7f

/** Крупный шрифт в настройках: пора менять раскладку на столбец. */
val isHugeText: Boolean @Composable get() = LocalDensity.current.fontScale >= HUGE_TEXT

/** Цифры в кругах и подписи меню растут только до этого размера, иначе не помещаются в свои круги. */
internal const val MAX_FIXED_SCALE = 1.3f

/** Значок или флаг рядом с текстом в несколько строк: стоит по середине первой. [style] — стиль этого текста. */
@Composable
internal fun FirstLine(style: TextStyle, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val height = with(LocalDensity.current) { style.lineHeight.toDp() }
    Box(modifier.height(height).wrapContentHeight(unbounded = true)) { content() }
}

/** Содержимое постоянного размера: круг с номером, подпись меню, метка карты. */
@Composable
fun LimitedFontScale(max: Float = MAX_FIXED_SCALE, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    if (density.fontScale <= max) {
        content()
    } else {
        CompositionLocalProvider(LocalDensity provides Density(density.density, max), content = content)
    }
}

private const val NBSP = '\u00A0'
private val UNIT = Regex("(\\d) (?=\\p{L})")
private val SHORT_WORD = Regex("(?<![\\p{L}\\d])([а-яёА-ЯЁ]{1,2}) (?=\\S)")

/**
 * Неразрывные пробелы: число не отрывается от единицы («1 ч 30 мин», «10 января»), а короткое слово
 * не остаётся в конце строки.
 */
fun String.withHardSpaces(): String =
    replace(UNIT) { "${it.groupValues[1]}$NBSP" }.replace(SHORT_WORD) { "${it.groupValues[1]}$NBSP" }

/**
 * Название: переносится по словам на сколько нужно строк, без многоточия. По слогам делится только слово,
 * которое целиком не помещается в строку.
 *
 * @param fit заголовок экрана или окна: слово, которому тесно из-за крупного шрифта, уменьшает его, а не
 * рвётся. Мельче 16 dp текст не становится
 * @param mark что подчеркнуть, без учёта регистра: совпадения с запросом в поиске
 * @param markColor цвет подчёркивания
 */
@Composable
fun RouteTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    mark: String? = null,
    markColor: Color = LocalContentColor.current,
    fit: Boolean = false,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val plain = remember(text) { text.replace(INNER_HYPHEN, "-$BREAK") }
    val glued = remember(plain) { plain.withHardSpaces() }
    val words = remember(plain) { WORD.findAll(plain).map { it.range }.toList() }
    var width by remember { mutableStateOf(Int.MAX_VALUE) }
    val shown = remember(plain, style, density, width, fit) {
        fun widest(style: TextStyle, words: List<String>) =
            words.maxOfOrNull { measurer.measure(it, style, softWrap = false).size.width } ?: 0

        val parts = words.map { plain.substring(it) }
        var fitted = style
        if (fit) {
            // Система растит мелкий шрифт сильнее крупного, поэтому нужный размер подбирается в несколько шагов.
            repeat(FIT_STEPS) {
                val need = widest(fitted, parts)
                val smallest = with(density) { MIN_FIT_SIZE / fitted.fontSize.toDp() }
                if (need > width && smallest < 1f) {
                    val factor = maxOf(width.toFloat() / need * 0.99f, smallest)
                    fitted = fitted.copy(fontSize = fitted.fontSize * factor, lineHeight = fitted.lineHeight * factor)
                }
            }
        }
        when {
            // По слогам. У языка «und» нет правил переноса, поэтому слова, которые помещаются, остаются целыми.
            widest(fitted, parts) > width -> buildAnnotatedString {
                append(plain)
                for (range in words) {
                    if (widest(fitted, listOf(plain.substring(range))) <= width) {
                        addStyle(WHOLE_WORD, range.first, range.last + 1)
                    }
                }
            } to fitted.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Heading)
            // Приклеенные друг к другу слова не помещаются в строку: тогда лучше обычные пробелы.
            widest(fitted, glued.split(' ', '\n', BREAK)) > width -> AnnotatedString(plain) to fitted
            else -> AnnotatedString(glued) to fitted
        }
    }
    var lines by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = shown.first,
        modifier = modifier
            .drawBehind { lines?.let { drawMarks(it, mark, markColor) } }
            .layout { measurable, constraints ->
                width = constraints.maxWidth
                val placeable = measurable.measure(constraints)
                // Ширина — по самой длинной строке, а не вся доступная: флаг встаёт сразу за названием.
                val text = lines?.takeIf { textAlign == null && it.size.width == placeable.width }
                val right = text?.let { ceil((0 until it.lineCount).maxOf(it::getLineRight)).toInt() } ?: placeable.width
                layout(right.coerceIn(constraints.minWidth, placeable.width.coerceAtLeast(constraints.minWidth)), placeable.height) {
                    placeable.place(0, 0)
                }
            },
        style = shown.second,
        color = color,
        textAlign = textAlign,
        onTextLayout = { lines = it },
    )
}

/** Мельче заголовок не уменьшается: это размер названия в списке. */
private val MIN_FIT_SIZE = 16.dp
private const val FIT_STEPS = 3

/** Место, где строку можно перенести без знака. После дефиса внутри слова система сама этого не делает. */
private const val BREAK = '\u200B'
private val INNER_HYPHEN = Regex("(?<=\\p{L})-(?=\\p{L})")
private val WORD = Regex("[^\\s$BREAK]+")
private val WHOLE_WORD = SpanStyle(localeList = LocaleList("und"))

/** Где в тексте встречается [mark]: без учёта регистра, вида пробелов и мест переноса. */
internal fun markRanges(text: String, mark: String?): List<IntRange> {
    val query = mark?.trim()?.replace(NBSP, ' ')
    if (query.isNullOrEmpty()) return emptyList()
    val pattern = query.split('-').joinToString("-$BREAK?") { Regex.escape(it) }
    return Regex(pattern, RegexOption.IGNORE_CASE).findAll(text.replace(NBSP, ' ')).map { it.range }.toList()
}

/** Линия 2 под совпадениями, отступ 4 от основания букв; совпадение на две строки подчёркивается в обеих. */
private fun DrawScope.drawMarks(lines: TextLayoutResult, mark: String?, color: Color) {
    val text = lines.layoutInput.text.text
    for (range in markRanges(text, mark)) {
        range.filterNot { text[it].isWhitespace() && it == lines.getLineEnd(lines.getLineForOffset(it)) - 1 }
            .groupBy { lines.getLineForOffset(it) }
            .forEach { (line, letters) ->
                val boxes = letters.map { lines.getBoundingBox(it) }
                val left = boxes.minOf { it.left }
                drawRect(
                    color,
                    Offset(left, lines.getLineBaseline(line) + 4.dp.toPx()),
                    Size(boxes.maxOf { it.right } - left, 2.dp.toPx()),
                )
            }
    }
}
