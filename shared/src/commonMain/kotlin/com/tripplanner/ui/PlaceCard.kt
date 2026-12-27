package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Category
import com.tripplanner.model.Destination
import com.tripplanner.model.Place
import com.tripplanner.res.Res
import com.tripplanner.res.catalog_add_to_trip
import com.tripplanner.res.catalog_hidden
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.IconButtonKind
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.isHugeText
import com.tripplanner.ui.kit.withHardSpaces
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.time.Clock
import org.jetbrains.compose.resources.stringResource

/** Промежуток между карточками одного ряда. */
internal val PlaceCardGap = 16.dp

/** Под карточкой, до следующего ряда. */
private val ROW_GAP = 20.dp

private val PHOTO_HEIGHT = 112.dp

/** Сколько карточек в ряд помещается в [width]: на телефоне две, при очень крупном шрифте — одна. */
@Composable
internal fun placeColumns(width: Dp): Int {
    val min = if (isHugeText) 280.dp else 160.dp
    return ((width + PlaceCardGap) / (min + PlaceCardGap)).toInt().coerceAtLeast(if (isHugeText) 1 else 2)
}

internal fun placeCardWidth(width: Dp, columns: Int): Dp = (width - PlaceCardGap * (columns - 1)) / columns

/**
 * Сколько строк отвести под название каждой карточке ряда, чтобы подписи под ними стояли вровень;
 * 0 — не выравнивать. Если названия отличаются больше чем на строку, под коротким вышла бы дыра.
 */
@Composable
internal fun rowNameLines(names: List<String>, width: Dp): Int {
    val style = RouteText.t3
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    return remember(names, width, style, density) {
        val constraints = Constraints(maxWidth = with(density) { width.roundToPx() }.coerceAtLeast(1))
        alignedLines(names.map { measurer.measure(it.withHardSpaces(), style, constraints = constraints).lineCount })
    }
}

internal fun alignedLines(lines: List<Int>): Int = if (lines.max() - lines.min() == 1) lines.max() else 0

private const val KM_PER_DEGREE = 111.32

/**
 * Город поездки, в котором стоит место; null — ни в одном. По нему берётся цвет: в [Place.city]
 * бывает район или пригород, и у мест одного города цвета вышли бы разными.
 */
internal fun Place.cityName(cities: List<Destination>): String? {
    fun Destination.distanceKm(): Double {
        val dLon = (lon - this@cityName.lon).let { it - 360 * round(it / 360) }
        return hypot(lat - this@cityName.lat, dLon * cos(lat * PI / 180)) * KM_PER_DEGREE
    }
    return cities.filter { it.distanceKm() <= it.radiusKm }.minByOrNull { it.distanceKm() }?.name
}

/**
 * Место в сетке каталога: снимок, название, категория и время на посещение.
 *
 * @param category null — справочник категорий ещё не получен
 * @param colors цвета города, в котором место стоит
 * @param showCity показать `city` места после времени
 * @param query что ищут: совпадения в названии подчёркиваются
 * @param nameLines сколько строк отвести под название, из [rowNameLines]
 * @param onAdd добавить место в поездку; null — кнопки нет
 */
@Composable
internal fun PlaceCard(
    place: Place,
    category: Category?,
    colors: CityColors,
    showCity: Boolean,
    query: String,
    nameLines: Int,
    onClick: () -> Unit,
    onAdd: (() -> Unit)?,
) {
    Box(Modifier.padding(bottom = ROW_GAP)) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
            Box(Modifier.fillMaxWidth().height(PHOTO_HEIGHT).clip(RouteShapes.Control)) {
                PlacePhoto(place, category, colors, Modifier.fillMaxSize())
                // «Скрыто» видит только модератор: обычная выдача таких мест не содержит.
                if (!place.isPublished) {
                    Text(
                        stringResource(Res.string.catalog_hidden),
                        style = RouteText.t5Bold,
                        color = LocalRouteColors.current.ink,
                        modifier = Modifier
                            .padding(8.dp)
                            .background(LocalRouteColors.current.bg, RouteShapes.MenuItem)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            val nameStyle = RouteText.t3
            RouteTitle(
                place.name,
                Modifier.padding(top = 10.dp).heightIn(min = nameStyle.linesHeight(nameLines)),
                nameStyle,
                mark = query,
                markColor = colors.line,
            )
            category?.let {
                Detail(it.icon, LocalRouteColors.current.mut, Modifier.padding(top = 4.dp)) { RouteTitle(it.name, style = RouteText.t5) }
            }
            PlaceDuration(place, showCity, hasCategory = category != null)
        }
        if (onAdd != null) {
            RouteIconButton(
                RouteIcons.Plus,
                stringResource(Res.string.catalog_add_to_trip),
                onAdd,
                Modifier.align(Alignment.TopEnd).padding(4.dp),
                kind = IconButtonKind.Main,
                compact = true,
            )
        }
    }
}

@Composable
private fun PlaceDuration(place: Place, showCity: Boolean, hasCategory: Boolean) {
    Detail(RouteIcons.Clock, LocalRouteColors.current.ink, Modifier.padding(top = if (hasCategory) 2.dp else 4.dp)) {
        Text(
            buildAnnotatedString {
                withStyle(RouteText.t5Bold.toSpanStyle()) {
                    append(formatDuration(place.visitDurationMin).withHardSpaces())
                }
                place.city?.takeIf { showCity }?.let { append(", $it") }
            },
            style = RouteText.t5,
        )
    }
}

/** Строка сведений: мелкий значок на оси первой строки текста. */
@Composable
internal fun Detail(icon: ImageVector, color: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CompositionLocalProvider(LocalContentColor provides color) {
            Box(Modifier.height(RouteText.t5.linesHeight(1)), contentAlignment = Alignment.Center) {
                RouteIcon(icon, null, size = 16.dp)
            }
            content()
        }
    }
}

@Composable
private fun TextStyle.linesHeight(lines: Int): Dp = with(LocalDensity.current) { lineHeight.toDp() * lines }

/**
 * Снимок места. Нет его или он не загрузился — на том же месте [PlacePhotoFallback]: вид места
 * без снимка задаётся только там.
 */
@Composable
private fun PlacePhoto(place: Place, category: Category?, colors: CityColors, modifier: Modifier = Modifier) {
    val url = place.imageUrl
    if (url == null) {
        PlacePhotoFallback(category, colors, modifier)
    } else {
        NetworkImage(
            url = LocalImageUrls.current.card(url),
            contentDescription = null,
            modifier = modifier,
            fallback = { PlacePhotoFallback(category, colors, Modifier.fillMaxSize()) },
        )
    }
}

/** Место без снимка: цвет города и значок категории, если она известна. */
@Composable
internal fun PlacePhotoFallback(category: Category?, colors: CityColors, modifier: Modifier, iconSize: Dp = 48.dp) {
    Box(modifier.background(colors.sign), contentAlignment = Alignment.Center) {
        category?.let { RouteIcon(it.icon, null, size = iconSize, tint = colors.onSign) }
    }
}

/** Заготовка [PlaceCard]. */
@Composable
internal fun PlaceCardSkeleton() {
    Column(Modifier.padding(bottom = ROW_GAP), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Bone(Modifier.fillMaxWidth().height(PHOTO_HEIGHT), RouteShapes.Control)
        BoneLine(0.85f, 20.dp)
        BoneLine(0.6f, 16.dp)
        BoneLine(0.45f, 16.dp)
    }
}

/** Заготовки карточек на всю ширину сетки, столько же в ряд, сколько будет карточек. */
@Composable
internal fun PlaceCardsSkeleton(columns: Int, rows: Int = 3) {
    Column {
        repeat(rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(PlaceCardGap)) {
                repeat(columns) { Box(Modifier.weight(1f)) { PlaceCardSkeleton() } }
            }
        }
    }
}
