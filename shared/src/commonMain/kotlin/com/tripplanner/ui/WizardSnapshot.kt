package com.tripplanner.ui

import com.tripplanner.model.AppJson
import com.tripplanner.model.Destination
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Pace
import com.tripplanner.model.PointAddress
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.TripPlanRequest
import com.tripplanner.model.TripStart
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Точка и её адрес: ключом в JSON точка быть не может. */
@Serializable
internal data class KnownAddress(val point: GeoPoint, val address: PointAddress)

/**
 * Выбор пользователя в мастере — то, что переживает выгрузку приложения системой. Ответов сервера
 * здесь нет: система хранит немного, а план и отели запрашиваются заново.
 */
@Serializable
internal data class WizardSnapshot(
    val step: WizardStep,
    val cities: List<Destination>,
    val mapCenter: GeoPoint,
    val mapZoom: Double,
    val start: LocalDate?,
    val end: LocalDate?,
    val datesConfirmed: Boolean,
    val pickingDates: Boolean,
    val ownDays: Map<String, Int>,
    val startCity: Int,
    val starts: Map<String, TripStart>,
    val addresses: List<KnownAddress> = emptyList(),
    val fill: TripFill?,
    val interests: Set<String>,
    val profile: TravelProfile,
    val profileChosen: Boolean = false,
    val pace: Pace,
    val removed: Set<String>,
    val removedFrom: TripPlanRequest? = null,
    val included: Map<String, List<IncludedPlace>> = emptyMap(),
    val withoutPlan: Boolean,
    val ownTitle: String?,
) {
    val camera: MapCamera get() = MapCamera(mapCenter, mapZoom)

    val state: TripWizardState
        get() = TripWizardState(
            // Подобранный план не хранится: чтобы сохранить поездку с ним, его нужно подобрать снова.
            step = if (step == WizardStep.Name && fill == TripFill.Auto && !withoutPlan) WizardStep.Plan else step,
            cities = cities,
            start = start,
            end = end,
            datesConfirmed = datesConfirmed,
            pickingDates = pickingDates,
            ownDays = ownDays,
            startCity = startCity,
            starts = starts,
            addresses = addresses.associate { it.point to it.address },
            fill = fill,
            interests = interests,
            profile = profile,
            profileChosen = profileChosen,
            pace = pace,
            removed = removed,
            removedFrom = removedFrom,
            included = included,
            withoutPlan = withoutPlan,
            ownTitle = ownTitle,
        )

    fun encode(): String = AppJson.encodeToString(serializer(), this)

    companion object {
        fun of(state: TripWizardState, camera: MapCamera) = WizardSnapshot(
            step = state.step,
            cities = state.cities,
            mapCenter = camera.center,
            mapZoom = camera.zoom,
            start = state.start,
            end = state.end,
            datesConfirmed = state.datesConfirmed,
            pickingDates = state.pickingDates,
            ownDays = state.ownDays,
            startCity = state.startCity,
            starts = state.starts,
            // Выбранные точки и центры городов: об одной точке источник не спрашивают дважды.
            addresses = (state.starts.values.map { it.point } + state.cities.map { it.point }).distinct().mapNotNull { point ->
                state.addresses[point]?.let { KnownAddress(point, it) }
            },
            fill = state.fill,
            interests = state.interests,
            profile = state.profile,
            profileChosen = state.profileChosen,
            pace = state.pace,
            removed = state.removed,
            removedFrom = state.removedFrom,
            included = state.included,
            withoutPlan = state.withoutPlan,
            ownTitle = state.ownTitle,
        )

        /** null — запись не разобрать: её оставила другая версия приложения. */
        fun decode(json: String): WizardSnapshot? = runCatching { AppJson.decodeFromString(serializer(), json) }.getOrNull()
    }
}
