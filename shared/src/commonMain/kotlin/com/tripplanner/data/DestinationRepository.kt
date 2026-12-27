package com.tripplanner.data

import com.tripplanner.model.Country
import com.tripplanner.model.Destination
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.PointAddress
import io.ktor.http.HttpStatusCode

/** Направления поездок: населённые пункты мира по названию и по точке на карте. */
class DestinationRepository(private val api: Api) {
    suspend fun countries(): List<Country> = api.countries()

    /** Города, название которых начинается с [query]; [country] — код страны, null — по всему миру. */
    suspend fun search(query: String, country: String? = null): List<Destination> {
        val text = query.trim().takeSymbols(MAX_DESTINATION_NAME_LENGTH)
        // Пустой запрос сервер отклоняет.
        return if (text.isEmpty()) emptyList() else api.searchDestinations(text, country, SEARCH_LIMIT)
    }

    /**
     * Город для точки на карте.
     *
     * @param name подпись, на которую нажали, или название, которое дал пользователь; с ним
     *   ответ есть всегда
     * @return null — рядом нет ни одного населённого пункта
     */
    suspend fun resolve(point: GeoPoint, name: String? = null): Destination? = try {
        api.resolveDestination(
            point.copy(lon = normalizeLongitude(point.lon)),
            name?.trim()?.takeSymbols(MAX_DESTINATION_NAME_LENGTH)?.ifEmpty { null },
        )
    } catch (e: ApiException) {
        if (e.status == HttpStatusCode.NotFound.value) null else throw e
    }

    suspend fun address(point: GeoPoint): PointAddress =
        api.address(point).let { it.copy(address = it.address?.trim()?.ifEmpty { null }?.takeSymbols(MAX_START_NAME_LENGTH)) }

    private companion object {
        const val SEARCH_LIMIT = 10
    }
}

/** Карта повторяется по горизонтали, и за 180-м меридианом её долгота продолжает расти. */
fun normalizeLongitude(lon: Double): Double = if (lon in -180.0..180.0) lon else (lon + 180.0).mod(360.0) - 180.0
