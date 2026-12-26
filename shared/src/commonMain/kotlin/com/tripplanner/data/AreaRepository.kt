package com.tripplanner.data

import com.tripplanner.model.Area
import com.tripplanner.model.AreaRequest
import com.tripplanner.model.Destination
import com.tripplanner.model.HotelPage
import com.tripplanner.model.TripPlan
import com.tripplanner.model.TripPlanRequest

/** Места и отели городов, которые сервер собирает по запросу, и план поездки из них. */
class AreaRepository(private val api: Api) {
    /** Начинает загрузку мест города, а если она уже идёт или закончилась — возвращает её состояние. */
    suspend fun request(city: Destination): Area = api.requestArea(
        if (city.id != null) {
            AreaRequest(destinationId = city.id)
        } else {
            AreaRequest(lat = city.lat, lon = city.lon, name = city.name)
        },
    )

    suspend fun area(id: String): Area = api.area(id)

    suspend fun hotels(areaId: String, query: String, limit: Int, offset: Int): HotelPage =
        api.hotels(areaId, query, limit, offset)

    suspend fun plan(request: TripPlanRequest): TripPlan = api.tripPlan(request)
}
