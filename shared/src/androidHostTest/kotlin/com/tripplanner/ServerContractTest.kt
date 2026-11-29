package com.tripplanner

import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.ApiException
import com.tripplanner.data.SessionStore
import com.tripplanner.data.newId
import com.tripplanner.data.nowIso
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.PlanRequest
import com.tripplanner.model.RouteRequest
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.Trip
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import com.tripplanner.model.UserUpdate
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Контрактный тест: клиент приложения против настоящего запущенного сервера с загруженным
 * каталогом. Ловит расхождения в именах полей и форматах, которые не видны заглушкам.
 *
 * По умолчанию пропускается. Запуск:
 *   PLANNER_API_URL=http://localhost:8000 ./gradlew :shared:testAndroidHostTest \
 *     --tests "com.tripplanner.ServerContractTest" --rerun
 */
class ServerContractTest {
    private val serverUrl: String? = System.getenv("PLANNER_API_URL")

    @Test
    fun clientAndServerAgreeOnFormats() = runTest {
        val url = serverUrl
        if (url == null) {
            println("PLANNER_API_URL is not set, contract test skipped")
            return@runTest
        }
        val session = SessionStore(MapSettings()).apply { this.serverUrl = url }
        val api = Api(session)

        // Регистрация и профиль
        val email = "contract-${System.currentTimeMillis()}@example.com"
        val auth = api.register(email, "contract-test-1", "Контракт")
        session.saveTokens(auth.tokens)
        session.saveUser(auth.user)
        assertEquals(email, api.me().email)
        assertEquals(listOf("museum"), api.updateMe(UserUpdate(interests = listOf("museum"))).interests)

        // Каталог
        assertTrue(api.categories().any { it.slug == "museum" && it.defaultVisitMin > 0 })
        val city = api.cities().first()
        assertTrue(city.placesCount > 0)
        val page = api.places(query = "музей", categories = listOf("museum"), city = null, limit = 5, offset = 0)
        assertTrue(page.items.isNotEmpty() && page.items.size <= 5 && page.total >= page.items.size)
        assertTrue(page.items.all { it.category == "museum" })
        val place = api.place(page.items.first().id)
        assertEquals(page.items.first().name, place.name)
        assertTrue(place.visitDurationMin > 0)

        // Синхронизация: отправленное возвращается без потерь
        val trip = Trip(newId(), "Контрактная поездка", "Описание", "2027-05-01", "2027-05-02", updatedAt = nowIso())
        val item = TripItem(
            newId(), trip.id, placeId = place.id, dayIndex = 1, position = 0,
            startTime = "10:30:00", durationMin = 45, updatedAt = nowIso(),
        )
        val note = TripNote(newId(), trip.id, itemId = item.id, text = "Заметка", createdAt = nowIso(), updatedAt = nowIso())
        val synced = api.sync(SyncRequest(0, listOf(trip), listOf(item), listOf(note)))
        assertTrue(synced.rejected.isEmpty(), "rejected: ${synced.rejected}")
        assertTrue(synced.cursor > 0)
        val returnedTrip = synced.trips.single()
        assertEquals(trip.copy(updatedAt = returnedTrip.updatedAt), returnedTrip)
        val returnedItem = synced.items.single()
        assertEquals(item.copy(updatedAt = returnedItem.updatedAt), returnedItem)
        assertEquals("Заметка", synced.notes.single().text)
        assertEquals(item.id, synced.notes.single().itemId)
        assertEquals(place.id, synced.places.single().id)
        // Второе устройство получает то же самое, а после курсора — ничего.
        assertEquals(listOf(trip.id), api.sync(SyncRequest(0, emptyList(), emptyList(), emptyList())).trips.map { it.id })
        assertTrue(api.sync(SyncRequest(synced.cursor, emptyList(), emptyList(), emptyList())).trips.isEmpty())

        // Фотография: загрузка настоящего JPEG и заметка со ссылкой на него
        val photoUrl = api.uploadImage(sampleJpeg())
        assertTrue(photoUrl.startsWith("/media/") && photoUrl.endsWith(".jpg"), photoUrl)
        val withPhoto = note.copy(photos = listOf(photoUrl), updatedAt = nowIso())
        val resynced = api.sync(SyncRequest(synced.cursor, emptyList(), emptyList(), listOf(withPhoto)))
        assertEquals(listOf(photoUrl), resynced.notes.single().photos)

        // Устройство для напоминаний: регистрация и снятие с регистрации
        api.registerDevice("contract-device-token", "android", "Europe/Kaliningrad")
        api.registerDevice("contract-device-token", "android", "Europe/Moscow")
        api.unregisterDevice("contract-device-token")
        assertEquals(422, assertFailsWith<ApiException> { api.registerDevice("t", "android", "Mars/Olympus") }.status)

        // Маршрут и рекомендации
        val start = GeoPoint(city.lat, city.lon)
        val route = api.route(RouteRequest("foot", listOf(start, GeoPoint(place.lat, place.lon))))
        assertTrue(route.geometry.coordinates.size >= 2 && route.legs.size == 1 && route.distanceM > 0)
        val plan = api.plan(PlanRequest(start, days = 2, interests = listOf("museum"), profile = "foot", pace = "normal", dayStart = "10:00:00"))
        assertEquals(listOf(0, 1), plan.days.map { it.dayIndex })
        assertTrue(plan.days.first().stops.isNotEmpty())
        assertTrue(plan.days.first().stops.first().startTime >= "10:00:00")

        // Ошибки сервера доходят с кодом и текстом
        val error = assertFailsWith<ApiException> { api.login(email, "wrong-password") }
        assertEquals(401, error.status)
        assertEquals("Invalid email or password", error.message)
    }

    private fun sampleJpeg(): ByteArray {
        val image = BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB)
        return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
    }
}
