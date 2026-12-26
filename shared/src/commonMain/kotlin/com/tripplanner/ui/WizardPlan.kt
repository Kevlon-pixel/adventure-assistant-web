package com.tripplanner.ui

import com.tripplanner.data.PlannedTripItem
import com.tripplanner.model.PlanStop
import com.tripplanner.model.RouteLeg
import com.tripplanner.model.TripPlan
import com.tripplanner.model.TripPlanDay
import com.tripplanner.model.TripPlanRequest
import com.tripplanner.ui.base.UiText
import kotlinx.serialization.Serializable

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
 * Место подобранного плана.
 *
 * @property travel дорога до него; null — место перед ним убрали, и сервер эту дорогу не считал
 */
data class PlannedStop(val stop: PlanStop, val travel: RouteLeg?)

/**
 * День подобранного плана без убранных мест. Всё, что после этого перестало быть верным, — null:
 * сам пересчитать дорогу мастер не может.
 */
data class PlannedDay(
    val dayIndex: Int,
    val destinationIndex: Int,
    val stops: List<PlannedStop>,
    val distanceM: Double?,
    val durationMin: Int?,
    val returnLeg: RouteLeg?,
)

/** Чем одно место плана отличается от другого: одно и то же место может стоять в разных днях. */
internal fun stopKey(dayIndex: Int, placeId: String): String = "$dayIndex/$placeId"

/** Место, о котором говорит ключ [stopKey]. */
internal fun stopPlace(key: String): String = key.substringAfter('/')

internal fun TripPlanDay.without(removed: Set<String>): PlannedDay {
    fun PlanStop.stays() = stopKey(dayIndex, place.id) !in removed
    val kept = stops.mapIndexedNotNull { index, stop ->
        if (!stop.stays()) return@mapIndexedNotNull null
        val known = index == 0 || stops[index - 1].stays()
        PlannedStop(stop, if (known) RouteLeg(stop.travelDistanceM, stop.travelDurationS) else null)
    }
    val whole = kept.size == stops.size
    return PlannedDay(
        dayIndex = dayIndex,
        destinationIndex = destinationIndex,
        stops = kept,
        distanceM = distanceM.takeIf { whole },
        durationMin = durationMin.takeIf { whole },
        returnLeg = returnLeg.takeIf { stops.lastOrNull()?.stays() == true },
    )
}

/** Пункты поездки для этого дня. */
internal fun PlannedDay.items(): List<PlannedTripItem> = stops.map { (stop, _) ->
    PlannedTripItem(stop.place, dayIndex, stop.startTime.toString(), stop.durationMin)
}
