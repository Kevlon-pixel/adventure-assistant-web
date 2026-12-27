package com.tripplanner.ui

import com.tripplanner.data.PlannedTripItem
import com.tripplanner.model.PlanStop
import com.tripplanner.model.RouteLeg
import com.tripplanner.model.TripPlan
import com.tripplanner.model.TripPlanDay
import com.tripplanner.model.TripPlanRequest
import com.tripplanner.ui.base.UiText
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * План и запрос, на который сервер им ответил.
 *
 * @property refused важные места, которые пробовали добавить, но они не поместились: снова не предлагаются
 */
data class PlanSuggestion(val request: TripPlanRequest, val plan: TripPlan, val refused: Set<String> = emptySet())

/** Важное место, добавленное в план пользователем. Название нужно, даже когда места в плане нет. */
@Serializable
data class IncludedPlace(val id: String, val name: String)

/**
 * Пересчёт плана ради важного места. Пока он идёт и если он не удался, действует прежний план.
 *
 * @property problem чем кончился пересчёт; null — ещё идёт
 */
data class PlaceChange(val placeId: String, val problem: UiText? = null) {
    val running: Boolean get() = problem == null
}

/**
 * Место подобранного плана с учётом правок пользователя.
 *
 * @property travel дорога до него; null — день с этого места начинается либо место перед ним убрали,
 *   и сервер эту дорогу не считал
 * @property startTime null — после увеличения времени посещения начало ушло за полночь
 */
data class PlannedStop(val stop: PlanStop, val travel: RouteLeg?, val startTime: LocalTime?, val durationMin: Int)

/**
 * День подобранного плана без убранных мест и с изменённым временем посещения. Всё, что после этого
 * перестало быть верным, — null: сам пересчитать дорогу мастер не может.
 *
 * @property durationMin весь день: посещения, дорога и возвращение к точке старта; null — часть мест убрана
 * @property endMinutes когда день кончается, в минутах от его полуночи; бывает и за следующей
 */
data class PlannedDay(
    val dayIndex: Int,
    val destinationIndex: Int,
    val stops: List<PlannedStop>,
    val distanceM: Double?,
    val durationMin: Int?,
    val returnLeg: RouteLeg?,
    val endMinutes: Int?,
) {
    /** Когда вернутся к точке старта; null — неизвестно или это уже другой день. */
    val returnTime: LocalTime? get() = endMinutes?.takeIf { returnLeg != null }?.let(::timeOfDay)

    /** Когда выходят из точки старта; null — неизвестно. */
    val beginTime: LocalTime? get() = beginMinutes?.takeIf { it >= 0 }?.let(::timeOfDay)

    /** Весь день, а если он не посчитан — то, что в нём известно: оставшиеся посещения и прежние отрезки дороги. */
    val knownMin: Int
        get() = durationMin
            ?: (stops.sumOf { it.durationMin } + ((stops.mapNotNull { it.travel } + listOfNotNull(returnLeg)).sumOf { it.durationS } / 60).toInt())

    /**
     * Не слишком ли день заполнен — судя по [knownMin] и по тому, когда он кончается: на месте убранного
     * остаётся промежуток, которого в [knownMin] нет.
     */
    val load: DayLoad
        get() = dayLoad(listOfNotNull(beginMinutes, endMinutes?.minus(knownMin)).maxOrNull(), knownMin)

    /** Когда выходят, в минутах от полуночи; null — мест в этом дне нет. */
    private val beginMinutes: Int?
        get() {
            if (durationMin != null) return endMinutes?.minus(durationMin)
            val first = stops.firstOrNull() ?: return null
            return first.stop.startTime.minutes() - ((first.travel?.durationS ?: 0.0) / 60).roundToInt()
        }
}

/** Чем одно место плана отличается от другого: одно и то же место может стоять в разных днях. */
internal fun stopKey(dayIndex: Int, placeId: String): String = "$dayIndex/$placeId"

/** Место, о котором говорит ключ [stopKey]. */
internal fun stopPlace(key: String): String = key.substringAfter('/')

/**
 * День после правок пользователя.
 *
 * @param removed убранные места, ключи [stopKey]
 * @param durations изменённое время посещения по [stopKey]; следующие места дня сдвигаются на разницу
 * @param fromStart день начинается и заканчивается в точке старта, а не у первого и последнего места
 */
internal fun TripPlanDay.edited(removed: Set<String>, durations: Map<String, Int>, fromStart: Boolean): PlannedDay {
    fun PlanStop.stays() = stopKey(dayIndex, place.id) !in removed
    var shift = 0
    val kept = stops.mapIndexedNotNull { index, stop ->
        if (!stop.stays()) return@mapIndexedNotNull null
        val known = if (index == 0) fromStart else stops[index - 1].stays()
        val duration = durations[stopKey(dayIndex, stop.place.id)] ?: stop.durationMin
        PlannedStop(
            stop = stop,
            travel = if (known) RouteLeg(stop.travelDistanceM, stop.travelDurationS) else null,
            startTime = stop.startTime.shifted(shift),
            durationMin = duration,
        ).also { shift += duration - stop.durationMin }
    }
    val whole = kept.size == stops.size
    val back = returnLeg.takeIf { fromStart && stops.lastOrNull()?.stays() == true }
    return PlannedDay(
        dayIndex = dayIndex,
        destinationIndex = destinationIndex,
        stops = kept,
        distanceM = distanceM.takeIf { whole },
        durationMin = (durationMin + shift).takeIf { whole },
        returnLeg = back,
        endMinutes = kept.lastOrNull()?.stop?.let { last ->
            last.startTime.minutes() + last.durationMin + shift + ((back?.durationS ?: 0.0) / 60).roundToInt()
        },
    )
}

/** Время на [minutes] позже; null — это уже другой день. */
private fun LocalTime.shifted(minutes: Int): LocalTime? {
    if (minutes == 0) return this
    return timeOfDay(minutes() + minutes)
}

private fun LocalTime.minutes(): Int = hour * 60 + minute

private fun timeOfDay(minutes: Int): LocalTime? =
    if (minutes in 0 until 24 * 60) LocalTime(minutes / 60, minutes % 60) else null

/** Пункты поездки для этого дня. */
internal fun PlannedDay.items(): List<PlannedTripItem> = stops.map {
    PlannedTripItem(it.stop.place, dayIndex, it.startTime?.toString(), it.durationMin)
}
