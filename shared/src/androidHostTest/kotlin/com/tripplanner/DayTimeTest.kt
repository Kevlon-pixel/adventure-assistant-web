package com.tripplanner

import com.tripplanner.model.LineGeometry
import com.tripplanner.model.Place
import com.tripplanner.model.PlannedItem
import com.tripplanner.model.Route
import com.tripplanner.model.RouteLeg
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripStart
import com.tripplanner.res.Res
import com.tripplanner.res.day_load_long
import com.tripplanner.res.day_load_overflow
import com.tripplanner.res.day_load_past_midnight
import com.tripplanner.res.day_too_far_car
import com.tripplanner.res.day_too_far_foot
import com.tripplanner.ui.DayLoad
import com.tripplanner.ui.DayOverview
import com.tripplanner.ui.DayTime
import com.tripplanner.ui.RouteState
import com.tripplanner.ui.TripState
import com.tripplanner.ui.dayLoad
import com.tripplanner.ui.dayLoadText
import com.tripplanner.ui.dayOverview
import com.tripplanner.ui.leaveTime
import com.tripplanner.ui.tooFarText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Сколько занимает день с посещениями и дорогой, когда он заканчивается и не перегружен ли. */
class DayTimeTest {
    private val hotel = TripStart("hotel", "Отель", 54.70, 20.50)

    private fun visit(start: LocalTime?, minutes: Int?, located: Boolean = true) =
        PlannedItem(
            TripItem("", "trip", dayIndex = 0, position = 0, startTime = start, durationMin = minutes, updatedAt = ""),
            Place("p", "Место", category = "museum", lat = 54.72, lon = 20.52, visitDurationMin = 60, popularity = 0.5)
                .takeIf { located },
        )

    /** День, в котором каждый отрезок дороги занимает [legMinutes]. */
    private fun day(
        vararg visits: PlannedItem,
        start: TripStart? = hotel,
        legMinutes: Int = 30,
        approximate: Boolean = false,
        distanceM: Double = 1000.0,
    ): TripState {
        val date = LocalDate(2027, 5, 1)
        val city = TripDestination(name = "Город", lat = 54.7, lon = 20.5, radiusKm = 5.0, days = 1, start = start)
        val state = TripState(
            trip = Trip("trip", "Поездка", startDate = date, endDate = date, updatedAt = "", destinations = listOf(city)),
            items = visits.toList(),
        )
        val legs = List((state.routePoints(0).size - 1).coerceAtLeast(0)) { RouteLeg(100.0, legMinutes * 60.0) }
        if (legs.isEmpty()) return state
        val route = Route(
            TravelProfile.Foot, distanceM, legs.sumOf { it.durationS }, LineGeometry(coordinates = emptyList()), legs, approximate,
        )
        return state.copy(route = RouteState.Ready(route))
    }

    @Test
    fun loadChangesOnlyAfterTwelveAndTwentyFourHours() {
        assertEquals(DayLoad.Normal, dayLoad(null, 12 * 60))
        assertEquals(DayLoad.Long, dayLoad(null, 12 * 60 + 1))
        assertEquals(DayLoad.Long, dayLoad(null, 24 * 60))
        assertEquals(DayLoad.Overflow, dayLoad(null, 24 * 60 + 1))
        // День заканчивается ровно в полночь — ещё помещается.
        assertEquals(DayLoad.Normal, dayLoad(14 * 60, 10 * 60))
        assertEquals(DayLoad.Overflow, dayLoad(14 * 60, 10 * 60 + 1))
    }

    @Test
    fun warningTellsLateStartFromTooManyPlaces() {
        assertNull(dayLoadText(DayLoad.Normal, 60))
        assertEquals(Res.string.day_load_long, dayLoadText(DayLoad.Long, 13 * 60))
        assertEquals(Res.string.day_load_past_midnight, dayLoadText(DayLoad.Overflow, 13 * 60 + 20))
        assertEquals(Res.string.day_load_past_midnight, dayLoadText(DayLoad.Overflow, 24 * 60))
        assertEquals(Res.string.day_load_overflow, dayLoadText(DayLoad.Overflow, 24 * 60 + 1))
    }

    @Test
    fun dayIncludesVisitsAllRoadsAndReturn() {
        val state = day(visit(LocalTime(10, 0), 60), visit(null, 90))

        // Выход в 9:30, дорога 3 × 30 минут, посещения 150 минут.
        assertEquals(DayTime(9 * 60 + 30, 240), state.dayOverview.total)
        assertEquals(30 * 60.0, state.returnLeg?.durationS)
        assertEquals(LocalTime(13, 30), state.returnTime)
    }

    @Test
    fun waitingBetweenTimedPlacesCounts() {
        val state = day(visit(LocalTime(9, 0), 60), visit(LocalTime(21, 0), 120))

        assertEquals(DayTime(8 * 60 + 30, 15 * 60), state.dayOverview.total)
        assertEquals(DayLoad.Long, state.dayOverview.total?.load)
        assertEquals(LocalTime(23, 30), state.returnTime)
    }

    @Test
    fun overlappingPlacesPushTheEndOfTheDay() {
        // Ко второму месту успеть нельзя: оно начнётся в 12:30, а не в 11:00.
        val state = day(visit(LocalTime(10, 0), 120), visit(LocalTime(11, 0), 60))

        assertEquals(LocalTime(14, 0), state.returnTime)
    }

    @Test
    fun returnAfterMidnightOverflowsTheDay() {
        val state = day(visit(LocalTime(22, 0), 120))

        assertEquals(DayLoad.Overflow, state.dayOverview.total?.load)
        assertNull(state.returnTime)
    }

    @Test
    fun onePlaceStillHasReturn() {
        assertEquals(DayTime(null, 120), day(visit(null, 60)).dayOverview.total)
        assertEquals(30 * 60.0, day(visit(null, 60)).returnLeg?.durationS)
        // Времени у места нет — когда вернёмся, неизвестно.
        assertNull(day(visit(null, 60)).returnTime)
    }

    @Test
    fun dayWithoutStartHasNoReturn() {
        val state = day(visit(LocalTime(10, 0), 60), visit(null, 60), start = null)

        assertEquals(DayTime(10 * 60, 150), state.dayOverview.total)
        assertNull(state.returnLeg)
        assertNull(state.returnTime)
        // Единственное место без старта: дороги нет, и это известно точно.
        assertEquals(DayTime(null, 60), day(visit(null, 60), start = null).dayOverview.total)
    }

    @Test
    fun incompleteSumIsNotShown() {
        val known = visit(LocalTime(10, 0), 60)
        assertNull(day(known, visit(null, null)).dayOverview.total)
        assertNull(day(known, visit(null, 60, located = false)).dayOverview.total)
        assertNull(day(known).copy(route = RouteState.Loading).dayOverview.total)
        assertNull(day().dayOverview.total)
        // Известная часть невелика — предупреждать не о чем.
        assertNull(day(known, visit(null, null)).dayOverview.atLeast)
        // Дальний маршрут прямыми скрыт: ни суммы, ни времени возврата.
        val far = day(known, approximate = true, distanceM = 25_257_000.0)
        assertNull(far.dayOverview.total)
        assertNull(far.returnLeg)
        assertNull(far.returnTime)
    }

    @Test
    fun hiddenRouteIsExplainedForEachWay() {
        // Токио пешком: посещений 10 часов, дорога 68 км прямыми.
        val foot = day(visit(null, 300), visit(null, 300), approximate = true, distanceM = 68_000.0)
        assertEquals(DayOverview(null, null, TravelProfile.Foot), foot.dayOverview)
        assertEquals(Res.string.day_too_far_foot, tooFarText(TravelProfile.Foot))

        val car = foot.copy(
            trip = foot.trip!!.copy(travelProfile = TravelProfile.Car),
            route = RouteState.Ready(foot.dayRoute!!.copy(profile = TravelProfile.Car, distanceM = 2_000_000.0)),
        )
        assertEquals(TravelProfile.Car, car.dayOverview.tooFar)
        assertEquals(Res.string.day_too_far_car, tooFarText(TravelProfile.Car))

        // Обычный маршрут, загрузка и ответ для другого способа — ещё не «слишком далеко».
        assertNull(day(visit(null, 60)).dayOverview.tooFar)
        assertNull(foot.copy(route = RouteState.Loading).dayOverview.tooFar)
        assertNull(foot.copy(trip = foot.trip!!.copy(travelProfile = TravelProfile.Car)).dayOverview.tooFar)
    }

    @Test
    fun knownPartAloneCanOverloadTheDay() {
        // Маршрута нет, посещений 13 часов.
        val noRoute = day(visit(null, 400), visit(null, 380)).copy(route = RouteState.Loading).dayOverview
        assertEquals(DayOverview(null, DayTime(null, 780), null), noRoute)
        // Ровно 12 часов — ещё не перегружен.
        assertNull(day(visit(null, 720)).copy(route = RouteState.Loading).dayOverview.atLeast)

        // Длительность одного места неизвестна, а с дорогой набралось 12 ч 30 мин.
        val noDuration = day(visit(null, 660), visit(null, null)).dayOverview
        assertEquals(DayOverview(null, DayTime(null, 750), null), noDuration)

        // У места посередине нет координат: известны два отрезка между остальными точками и возврат.
        val noPoint = day(visit(null, 240), visit(null, 240, located = false), visit(null, 240)).dayOverview
        assertEquals(DayOverview(null, DayTime(null, 810), null), noPoint)

        // Скрытый маршрут и перегруженные посещения: верно и то и другое.
        val far = day(visit(null, 800), approximate = true, distanceM = 68_000.0).dayOverview
        assertEquals(DayOverview(null, DayTime(null, 800), TravelProfile.Foot), far)
    }

    @Test
    fun knownPartPastMidnightWarnsAboutLateStart() {
        val part = day(visit(LocalTime(20, 0), 300)).copy(route = RouteState.Loading).dayOverview.atLeast

        assertEquals(DayTime(20 * 60, 300), part)
        assertEquals(DayLoad.Overflow, part?.load)
    }

    @Test
    fun nearApproximateRouteStillHasReturn() {
        assertEquals(30 * 60.0, day(visit(null, 60), approximate = true).returnLeg?.durationS)
    }

    @Test
    fun returnTimeNeedsOnlyTheLastPlace() {
        // У первого места длительность не задана: весь день не посчитать, а возврат — можно.
        val state = day(visit(null, null), visit(LocalTime(15, 0), 60))

        assertNull(state.dayOverview.total)
        assertEquals(LocalTime(16, 30), state.returnTime)
    }

    @Test
    fun leaveTimeIsShownOnlyWhenRoadIsReal() {
        assertEquals(LocalTime(9, 30), day(visit(LocalTime(10, 0), 60)).leaveTime)
        assertNull(day(visit(LocalTime(10, 0), 60), approximate = true).leaveTime)
        assertNull(day(visit(null, 60)).leaveTime)
        assertNull(day(visit(LocalTime(10, 0), null)).leaveTime)
        // До места час, а начинается оно в половине первого ночи: выйти нужно накануне.
        assertNull(day(visit(LocalTime(0, 30), 60), legMinutes = 60).leaveTime)
    }
}
