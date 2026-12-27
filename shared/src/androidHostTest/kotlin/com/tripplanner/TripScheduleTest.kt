package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.model.Place
import com.tripplanner.model.PlannedItem
import com.tripplanner.res.Res
import com.tripplanner.res.duration_shift_failed
import com.tripplanner.ui.DayLoad
import com.tripplanner.ui.TripEditViewModel
import com.tripplanner.ui.TripViewModel
import com.tripplanner.ui.base.uiText
import com.tripplanner.ui.dayOverview
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Время посещения со сдвигом следующих мест и даты, доступные при правке поездки. */
class TripScheduleTest : ScreenModelTest() {
    private object NoOfflineMaps : OfflineMaps {
        override fun observe(tripId: String): Flow<OfflineMapState> = flowOf(OfflineMapState.NotSaved)

        override suspend fun download(tripId: String, area: MapArea, style: MapStyle) = Unit

        override suspend fun resume(tripId: String) = Unit

        override suspend fun remove(tripId: String) = Unit

        override suspend fun retainOnly(tripIds: Set<String>) = Unit
    }

    /**
     * Поездка на два дня. В первом дне места стоят в порядке [starts] (null — без времени начала),
     * каждое на час; во втором — одно, в 12:00.
     */
    private suspend fun Env.trip(vararg starts: LocalTime?): String {
        val id = trips.saveTrip(null, "Калининград", null, LocalDate(2027, 5, 1), LocalDate(2027, 5, 2))
        (starts.toList() + LocalTime(12, 0)).forEachIndexed { index, start ->
            val place = Place(
                id = "place-$index", name = "Место $index", category = "museum", lat = 54.72, lon = 20.52,
                visitDurationMin = 60, popularity = 0.5,
            )
            trips.addPlace(id, place, dayIndex = if (index < starts.size) 0 else 1)
            val item = items(id).single { it.item.placeId == place.id }.item
            trips.setItemSchedule(item.id, start, item.durationMin)
        }
        return id
    }

    private suspend fun Env.items(tripId: String): List<PlannedItem> = trips.observeItems(tripId).first()

    private suspend fun Env.starts(tripId: String): List<LocalTime?> = items(tripId).map { it.item.startTime }

    private suspend fun Env.open(tripId: String, scope: CoroutineScope): TripViewModel =
        TripViewModel(tripId, trips, catalog, NoPhotos, NoOfflineMaps, scope).tracked()
            .also { model -> model.await { it.trip != null && it.items != null } }

    @Test
    fun followingPlacesOfTheDayMoveByTheDifference() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(LocalTime(9, 0), LocalTime(10, 0), null, LocalTime(13, 30))

        val shifted = env.trips.setItemDuration(env.items(id)[1].item.id, durationMin = 105, shiftFollowing = true)

        assertTrue(shifted)
        // Место до него, место без времени и другой день остаются на своих местах.
        assertEquals(
            listOf(LocalTime(9, 0), LocalTime(10, 0), null, LocalTime(14, 15), LocalTime(12, 0)),
            env.starts(id),
        )
        assertEquals(listOf<Int?>(60, 105, 60, 60, 60), env.items(id).map { it.item.durationMin })
    }

    @Test
    fun shorterVisitMovesFollowingPlacesEarlier() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(LocalTime(9, 0), LocalTime(10, 0))

        env.trips.setItemDuration(env.items(id)[0].item.id, durationMin = 30, shiftFollowing = true)

        assertEquals(listOf(LocalTime(9, 0), LocalTime(9, 30), LocalTime(12, 0)), env.starts(id))
    }

    @Test
    fun withoutTheMarkOnlyDurationChanges() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(LocalTime(9, 0), LocalTime(10, 0))

        assertTrue(env.trips.setItemDuration(env.items(id)[0].item.id, durationMin = 120, shiftFollowing = false))

        assertEquals(listOf(LocalTime(9, 0), LocalTime(10, 0), LocalTime(12, 0)), env.starts(id))
        assertEquals(120, env.items(id)[0].item.durationMin)
    }

    @Test
    fun nothingIsMovedPastMidnightAndTheReasonIsShown() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(LocalTime(18, 0), LocalTime(20, 0), LocalTime(23, 0))
        val model = env.open(id, backgroundScope)

        model.setItemDuration(env.items(id)[0].item.id, minutes = 120, shift = true)

        assertEquals(uiText(Res.string.duration_shift_failed), model.await { it.message != null }.message)
        // 23:00 ушло бы ровно на полночь — не сдвинулось ни одно место, а время посещения сохранено.
        assertEquals(listOf(LocalTime(18, 0), LocalTime(20, 0), LocalTime(23, 0), LocalTime(12, 0)), env.starts(id))
        assertEquals(120, env.items(id)[0].item.durationMin)
    }

    @Test
    fun shiftIsOfferedOnlyWhenThereIsSomethingToMove() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val id = env.trip(LocalTime(9, 0), LocalTime(10, 0), null)
        val state = env.open(id, backgroundScope).state.value
        val day = state.dayItems!!

        assertTrue(state.canShiftAfter(day[0]))
        // Дальше только место без времени, а следующий день не в счёт.
        assertFalse(state.canShiftAfter(day[1]))
        assertFalse(state.canShiftAfter(day[2]))
        // Прежнее время не задано — разницу считать не от чего.
        assertFalse(state.canShiftAfter(day[0].copy(item = day[0].item.copy(durationMin = null))))
    }

    @Test
    fun dayLoadFollowsEveryEditOfThePlan() = runTest(dispatcher) {
        // Каждый отрезок пути — полчаса.
        val env = Env { call, body ->
            if (call != "POST /routes") return@Env null
            val legs = List(body.split("\"lat\"").size - 2) { """{"distance_m":100.0,"duration_s":1800.0}""" }
            HttpStatusCode.OK to """{"profile":"foot","distance_m":100.0,"duration_s":1800.0,"geometry":{"type":"LineString",
                "coordinates":[]},"legs":[${legs.joinToString()}],"approximate":false}"""
        }
        val id = env.trip(null, null)
        val (first, second, other) = env.items(id).map { it.item.id }
        val model = env.open(id, backgroundScope)
        suspend fun awaitTotal(minutes: Int) = model.await { it.dayOverview.total?.totalMinutes == minutes }.dayOverview.total!!.load

        assertEquals(DayLoad.Normal, awaitTotal(150))
        model.setItemDuration(first, minutes = 700, shift = false)
        assertEquals(DayLoad.Long, awaitTotal(790))
        // Во втором дне место начиналось в 12:00: до него не успеть, день заканчивается за полночь.
        model.moveItemToDay(other, 0)
        assertEquals(DayLoad.Long, awaitTotal(880))
        model.setItemDuration(second, minutes = 720, shift = false)
        assertEquals(DayLoad.Overflow, awaitTotal(1540))
        model.removeItem(first)
        model.removeItem(second)
        assertEquals(DayLoad.Normal, awaitTotal(60))
        env.trips.addPlace(id, env.items(id).single().place!!, dayIndex = 0)
        assertEquals(DayLoad.Normal, awaitTotal(150))
    }

    // --- Даты поездки ---

    private val today = LocalDate(2027, 5, 10)

    private suspend fun Env.edit(start: LocalDate, end: LocalDate): TripEditViewModel {
        val id = trips.saveTrip(null, "Отпуск", null, start, end)
        return TripEditViewModel(id, trips, today).tracked().also { model -> model.await { it.ready } }
    }

    @Test
    fun futureTripCannotStartBeforeToday() = runTest(dispatcher) {
        val model = Env { _, _ -> null }.edit(LocalDate(2027, 6, 1), LocalDate(2027, 6, 3))
        val yesterday = LocalDate(2027, 5, 9)

        assertFalse(model.state.value.canPick(yesterday))
        assertTrue(model.state.value.canPick(today))
        model.edit { copy(startDate = yesterday) }
        assertFalse(model.state.value.canSave)
        model.edit { copy(startDate = this@TripScheduleTest.today) }
        assertTrue(model.state.value.canSave)
    }

    @Test
    fun startedTripKeepsItsStartAndChangesItsEnd() = runTest(dispatcher) {
        val start = LocalDate(2027, 5, 8)
        val model = Env { _, _ -> null }.edit(start, LocalDate(2027, 5, 12))

        assertTrue(model.state.value.canPick(start))
        // Другой прошедший день началом не станет, даже внутри поездки.
        assertFalse(model.state.value.canPick(LocalDate(2027, 5, 9)))
        model.edit { copy(endDate = LocalDate(2027, 5, 20)) }
        assertTrue(model.state.value.canSave)
        // Закончить поездку вчерашним днём нельзя.
        model.edit { copy(endDate = LocalDate(2027, 5, 9)) }
        assertFalse(model.state.value.canSave)
    }

    @Test
    fun pastTripIsRenamedWithoutChangingDates() = runTest(dispatcher) {
        val env = Env { _, _ -> null }
        val dates = LocalDate(2027, 4, 1) to LocalDate(2027, 4, 3)
        val model = env.edit(dates.first, dates.second)

        model.edit { copy(title = "Апрель у моря", description = "Было здорово") }
        model.save()

        val trip = env.trips.observeTrip(model.await { it.savedTripId != null }.savedTripId!!).first()!!
        assertEquals("Апрель у моря" to "Было здорово", trip.title to trip.description)
        assertEquals(dates, trip.startDate to trip.endDate)
    }
}
