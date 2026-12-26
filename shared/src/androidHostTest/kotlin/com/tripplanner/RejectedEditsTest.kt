package com.tripplanner

import com.tripplanner.model.AppJson
import com.tripplanner.model.Place
import com.tripplanner.model.SyncRejection
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.res.Res
import com.tripplanner.res.error_edits_rejected_in
import com.tripplanner.ui.TripsViewModel
import com.tripplanner.ui.base.uiText
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** Отказ сервера принять правки называет поездки, в которых они остались. */
class RejectedEditsTest : ScreenModelTest() {
    private val day = LocalDate(2027, 5, 1)

    @Test
    fun rejectionNamesItsTrips() = runTest(dispatcher) {
        // Не приняты пункт одной поездки и две заметки другой; третья принята целиком.
        val env = Env { _, body ->
            val sent = AppJson.decodeFromString(SyncRequest.serializer(), body)
            val rejected = sent.items.map { SyncRejection("item", it.id, "place_not_found") } +
                sent.notes.map { SyncRejection("note", it.id, "invalid") }
            val answer = SyncResponse(1, sent.trips, emptyList(), emptyList(), emptyList(), rejected)
            HttpStatusCode.OK to AppJson.encodeToString(SyncResponse.serializer(), answer)
        }.apply { signIn() }
        val withItem = env.trips.saveTrip(null, "Калининград", null, day, day)
        val withNotes = env.trips.saveTrip(null, "Светлогорск", null, day, day)
        env.trips.saveTrip(null, "Москва", null, day, day)
        val museum = Place(
            id = "place-1", name = "Музей янтаря", category = "museum", lat = 54.722, lon = 20.5226,
            visitDurationMin = 90, popularity = 0.8,
        )
        env.trips.addPlace(withItem, museum, 0)
        env.trips.saveNote(null, withNotes, "Первая")
        env.trips.saveNote(null, withNotes, "Вторая")
        val model = TripsViewModel(env.trips, env.sync).tracked()

        assertTrue(env.sync.syncNow())

        val error = model.await { it.syncError != null }.syncError
        assertEquals(uiText(Res.string.error_edits_rejected_in, "«Калининград», «Светлогорск»"), error)
    }
}
