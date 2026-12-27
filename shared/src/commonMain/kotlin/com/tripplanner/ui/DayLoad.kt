package com.tripplanner.ui

import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.tripplanner.model.TravelProfile
import com.tripplanner.res.Res
import com.tripplanner.res.day_load_at_least
import com.tripplanner.res.day_load_long
import com.tripplanner.res.day_load_long_at_least
import com.tripplanner.res.day_load_overflow
import com.tripplanner.res.day_load_past_midnight
import com.tripplanner.res.day_too_far_car
import com.tripplanner.res.day_too_far_foot
import com.tripplanner.ui.kit.RouteBanner
import com.tripplanner.ui.kit.RouteIcons
import kotlin.math.roundToInt
import kotlinx.datetime.LocalTime
import kotlinx.coroutines.flow.map
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.expressions.dsl.const

/** Насколько день заполнен: [Long] — утомительно много, [Overflow] — в сутки не помещается. */
enum class DayLoad { Normal, Long, Overflow }

private const val LONG_DAY_MIN = 12 * 60
private const val MINUTES_IN_DAY = 24 * 60

/**
 * @param startMinutes начало дня в минутах от полуночи; null — неизвестно
 * @param totalMinutes посещения, вся дорога и возврат к точке старта
 */
fun dayLoad(startMinutes: Int?, totalMinutes: Int): DayLoad = when {
    (startMinutes ?: 0) + totalMinutes > MINUTES_IN_DAY -> DayLoad.Overflow
    totalMinutes > LONG_DAY_MIN -> DayLoad.Long
    else -> DayLoad.Normal
}

/**
 * Сколько времени займёт день: посещения, дорога и ожидание между местами с заданным временем.
 *
 * @property startMinutes когда нужно выйти, в минутах от полуночи; null — времени нет ни у одного места
 */
internal data class DayTime(val startMinutes: Int?, val totalMinutes: Int) {
    val endMinutes: Int? get() = startMinutes?.plus(totalMinutes)
    val load: DayLoad get() = dayLoad(startMinutes, totalMinutes)
}

/**
 * Итог дня: что можно сказать о его времени. Вид от него отделён — экран только показывает готовое.
 *
 * @property total всё время дня; null — чего-то не хватает: длительности места, его координат или маршрута.
 *   Неполная сумма выглядела бы точной
 * @property atLeast известная часть дня, если уже она перегружает его; только когда [total] нет
 * @property tooFar способ, которым за день не добраться: маршрут скрыт как бессмысленный
 */
internal data class DayOverview(val total: DayTime?, val atLeast: DayTime?, val tooFar: TravelProfile?)

internal val TripState.dayOverview: DayOverview
    get() {
        val known = knownDayTime()
        val complete = dayLegs != null && dayItems.orEmpty().all { it.point() != null && it.item.durationMin != null }
        return DayOverview(
            total = known.takeIf { complete },
            atLeast = known?.takeIf { !complete && it.load != DayLoad.Normal },
            tooFar = profile.takeIf { dayRoute != null && dayLegs == null },
        )
    }

/**
 * Когда выйти из точки старта, чтобы успеть к первому месту со временем начала; null — неизвестно: дорога
 * посчитана по прямой, чего-то не хватает или выйти пришлось бы ещё накануне.
 */
internal val TripState.leaveTime: LocalTime?
    get() = dayOverview.total?.startMinutes
        ?.takeIf { it > 0 && route.shown?.approximate != true }
        ?.let { LocalTime(it / 60, it % 60) }

/** Время дня по тому, что известно: неизвестные посещение и дорога считаются нулём. null — мест нет. */
private fun TripState.knownDayTime(): DayTime? {
    val items = dayItems.orEmpty().ifEmpty { return null }
    val legs = dayLegs.orEmpty().map { it.durationS / 60 }
    // Отрезки соединяют только места с координатами. Без старта к первому из них дороги нет.
    var nextLeg = if (dayStart == null) -1 else 0
    val roads = items.map { if (it.point() == null) 0.0 else legs.getOrElse(nextLeg++) { 0.0 } }
    val visits = items.map { it.item.durationMin ?: 0 }
    val starts = items.map { it.item.startTime?.run { hour * 60 + minute } }
    val timed = starts.indexOfFirst { it != null }
    // Выйти нужно так, чтобы успеть к первому месту с заданным временем.
    val begin = starts.getOrNull(timed)?.let { start ->
        (start - roads.take(timed + 1).sum() - visits.take(timed).sum()).coerceAtLeast(0.0)
    }
    var now = begin ?: 0.0
    for (index in items.indices) {
        // Пришли раньше назначенного — ждём, позже — посещение начинается позже.
        now = maxOf(now + roads[index], starts[index]?.toDouble() ?: 0.0) + visits[index]
    }
    // Последний отрезок — возврат к точке старта.
    if (dayStart != null) now += legs.lastOrNull() ?: 0.0
    val start = begin?.roundToInt()
    return DayTime(start, now.roundToInt() - (start ?: 0))
}

/** Текст предупреждения; null — предупреждать не о чем. */
internal fun dayLoadText(load: DayLoad, totalMinutes: Int): StringResource? = when (load) {
    DayLoad.Normal -> null
    DayLoad.Long -> Res.string.day_load_long
    // В сутки места поместились бы, но день начинается слишком поздно.
    DayLoad.Overflow ->
        if (totalMinutes > MINUTES_IN_DAY) Res.string.day_load_overflow else Res.string.day_load_past_midnight
}

/**
 * Предупреждение о перегруженном дне. Ничего не запрещает: решает пользователь.
 *
 * @param atLeast известна только часть дня: на самом деле времени нужно не меньше [totalMinutes]
 */
@Composable
fun DayLoadNotice(load: DayLoad, totalMinutes: Int, modifier: Modifier = Modifier, atLeast: Boolean = false) {
    val text = dayLoadText(load, totalMinutes) ?: return
    val duration = formatDuration(totalMinutes)
    Notice(
        when {
            !atLeast -> stringResource(text, duration)
            // Здесь длительность открывает предложение.
            load == DayLoad.Long -> stringResource(Res.string.day_load_long_at_least, duration)
            else -> stringResource(text, stringResource(Res.string.day_load_at_least, duration))
        },
        modifier,
    )
}

internal fun tooFarText(profile: TravelProfile): StringResource = when (profile) {
    TravelProfile.Foot -> Res.string.day_too_far_foot
    TravelProfile.Car -> Res.string.day_too_far_car
}

/** Места так далеко друг от друга, что дорогу не посчитать. */
@Composable
internal fun TooFarNotice(profile: TravelProfile, modifier: Modifier = Modifier) =
    Notice(stringResource(tooFarText(profile)), modifier)

/** Спокойное предупреждение: заметно, но не ошибка. */
@Composable
private fun Notice(text: String, modifier: Modifier) = RouteBanner(
    text = text,
    icon = RouteIcons.Warning,
    modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    warn = true,
)
