package com.tripplanner.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import com.tripplanner.model.TripDestination
import kotlinx.datetime.LocalDate

/**
 * Дни подряд в одном городе поездки.
 *
 * @property city null — город поездки не задан
 * @property countryCode код страны для флага; null — не указан
 * @property firstDay номер первого из этих дней в поездке, с нуля
 */
@Immutable
data class CityDays(
    val city: String?,
    val countryCode: String?,
    val colors: CityColors,
    val firstDay: Int,
    val days: List<LocalDate>,
)

/**
 * Делит дни поездки по городам и даёт городам цвета. Карточка поездки, лента дней, план и карта берут цвета
 * отсюда, поэтому у города внутри поездки цвет один.
 *
 * @param cityByDay город каждого дня (`TripState.dayCities`, `citiesByDay`); у поездки без городов — пустой список
 */
@Composable
fun cityDays(days: List<LocalDate>, cityByDay: List<TripDestination>): List<CityDays> {
    val colors = LocalRouteColors.current
    return remember(days, cityByDay, colors) {
        val runs = splitByCity(days.size, cityByDay.map { it.name })
        val slots = tripSlots(runs.mapNotNull { it.first })
        runs.mapIndexed { i, (city, range) ->
            CityDays(
                city = city,
                countryCode = cityByDay.getOrNull(range.first)?.countryCode,
                colors = if (city == null) colors.noCity else colors.cities[slots[i]],
                firstDay = range.first,
                days = days.slice(range),
            )
        }
    }
}

/** Отрезки одинаковых городов: название и номера дней. Без городов вся поездка — один отрезок. */
internal fun splitByCity(days: Int, cityByDay: List<String>): List<Pair<String?, IntRange>> {
    if (days == 0) return emptyList()
    if (cityByDay.size < days) return listOf(null to 0..<days)
    val starts = (0..<days).filter { it == 0 || cityByDay[it] != cityByDay[it - 1] }
    return starts.mapIndexed { i, start -> cityByDay[start] to start..<(starts.getOrNull(i + 1) ?: days) }
}
