package com.tripplanner

import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.ApiException
import com.tripplanner.data.SessionStore
import com.tripplanner.data.createHttpClient
import com.tripplanner.data.createImageHttpClient
import com.tripplanner.data.newId
import com.tripplanner.data.nowIso
import com.tripplanner.model.CategoryGroup
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Pace
import com.tripplanner.model.PlanRequest
import com.tripplanner.model.RouteRequest
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripItem
import com.tripplanner.model.TripNote
import com.tripplanner.model.TripPlanDestination
import com.tripplanner.model.TripPlanRequest
import com.tripplanner.model.TripStart
import com.tripplanner.model.UserUpdate
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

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

        // Гость: без входа доступны каталог, маршрут и подбор плана — поездки он ведёт на устройстве.
        val guestCity = api.cities().first()
        val guestStart = GeoPoint(guestCity.lat, guestCity.lon)
        val guestPlan = api.plan(
            PlanRequest(guestStart, days = 1, interests = listOf("museum"), profile = TravelProfile.Foot, pace = Pace.Normal, dayStart = LocalTime(10, 0)),
        )
        val guestStop = guestPlan.days.single().stops.first().place
        val guestRoute = api.route(RouteRequest(TravelProfile.Foot, listOf(guestStart, GeoPoint(guestStop.lat, guestStop.lon))))
        assertTrue(guestRoute.distanceM > 0)
        // План поездки: важное место вне интересов предлагается отдельно и встаёт в план по просьбе.
        val tripRequest = TripPlanRequest(
            destinations = listOf(
                TripPlanDestination(null, guestCity.name, guestCity.lat, guestCity.lon, radiusKm = 5.0, days = 1, start = null),
            ),
            interests = listOf("beach"),
            profile = TravelProfile.Foot,
            pace = Pace.Normal,
        )
        val tripPlan = api.tripPlan(tripRequest)
        assertTrue(tripPlan.unplacedPlaceIds.isEmpty())
        val highlight = tripPlan.highlights.first()
        assertEquals(0, highlight.destinationIndex)
        assertTrue(tripPlan.days.none { day -> day.stops.any { it.place.id == highlight.place.id } })
        val withHighlight = api.tripPlan(tripRequest.copy(includePlaceIds = listOf(highlight.place.id)))
        val placed = withHighlight.days.any { day -> day.stops.any { it.place.id == highlight.place.id } }
        assertEquals(!placed, highlight.place.id in withHighlight.unplacedPlaceIds)
        // Адрес точки знает внешний источник: он вправе не ответить, но тогда сервер называет срок.
        try {
            val address = api.address(GeoPoint(54.70640, 20.51170))
            assertTrue(address.address.orEmpty().isNotBlank())
            assertTrue(address.attribution.orEmpty().isNotBlank())
        } catch (e: ApiException) {
            assertEquals(503, e.status)
            assertTrue(e.retryAfterS != null)
        }
        // Остальное требует входа; отказ не должен считаться истёкшей сессией другого пользователя.
        assertEquals(401, assertFailsWith<ApiException> { api.me() }.status)

        // Регистрация и профиль
        val email = "contract-${System.currentTimeMillis()}@example.com"
        val auth = api.register(email, "contract-test-1", "Контракт")
        session.saveTokens(auth.tokens)
        session.saveUser(auth.user)
        assertEquals(email, api.me().email)
        assertEquals(listOf("museum"), api.updateMe(UserUpdate(interests = listOf("museum"))).interests)

        // Каталог
        assertTrue(api.categories().any { it.slug == "museum" && it.defaultVisitMin > 0 })
        // У категорий есть группа, знакомая приложению: по группам делится список интересов.
        assertEquals(CategoryGroup.Culture, api.categories().first { it.slug == "museum" }.knownGroup)
        assertTrue(api.categories().none { it.group.isBlank() })
        val city = api.cities().first()
        assertTrue(city.placesCount > 0)
        val page = api.places(query = "музей", categories = listOf("museum"), city = null, limit = 5, offset = 0)
        assertTrue(page.items.isNotEmpty() && page.items.size <= 5 && page.total >= page.items.size)
        assertTrue(page.items.all { it.category == "museum" })
        val place = api.place(page.items.first().id)
        assertEquals(page.items.first().name, place.name)
        assertTrue(place.visitDurationMin > 0)

        // Синхронизация: отправленное возвращается без потерь
        val trip = Trip(newId(), "Контрактная поездка", "Описание", LocalDate(2027, 5, 1), LocalDate(2027, 5, 2), updatedAt = nowIso())
            .copy(
                destinations = listOf(
                    TripDestination(
                        destinationId = 1, name = "Калининград", region = "Калининградская область", countryCode = "RU",
                        country = "Россия", lat = 54.7065, lon = 20.511, radiusKm = 15.0, days = 1,
                        start = TripStart("hotel", "Отель", 54.7075, 20.517, hotelId = "17"),
                    ),
                    TripDestination(name = "Зеленоградск", lat = 54.96, lon = 20.48, radiusKm = 2.5, days = 1),
                ),
                travelProfile = TravelProfile.Car,
            )
        val item = TripItem(
            newId(), trip.id, placeId = place.id, dayIndex = 1, position = 0,
            startTime = LocalTime(10, 30), durationMin = 45, updatedAt = nowIso(),
        )
        val note = TripNote(newId(), trip.id, itemId = item.id, text = "Заметка", createdAt = nowIso(), updatedAt = nowIso())
        val synced = api.sync(SyncRequest(0, listOf(trip), listOf(item), listOf(note)))
        assertTrue(synced.rejected.isEmpty(), "rejected: ${synced.rejected}")
        assertTrue(synced.cursor > 0)
        val returnedTrip = synced.trips.single()
        // Признак архива не прислан: новая поездка на сервере не в архиве.
        assertEquals(trip.copy(updatedAt = returnedTrip.updatedAt, archived = false), returnedTrip)
        val returnedItem = synced.items.single()
        assertEquals(item.copy(updatedAt = returnedItem.updatedAt), returnedItem)
        assertEquals("Заметка", synced.notes.single().text)
        assertEquals(item.id, synced.notes.single().itemId)
        assertEquals(place.id, synced.places.single().id)
        assertTrue(synced.knowsTravelProfile)
        // Чего приложение о поездке не знает, того не присылает: на сервере города и способ остаются.
        val renamed = trip.copy(title = "Переименована", destinations = null, travelProfile = null, updatedAt = nowIso())
        val kept = api.sync(SyncRequest(0, listOf(renamed), emptyList(), emptyList())).trips.single()
        assertEquals("Переименована", kept.title)
        assertEquals(trip.destinations to trip.travelProfile, kept.destinations to kept.travelProfile)
        // Архив: второе устройство узнаёт о нём после своего курсора; правка без признака его не снимает.
        val otherDevice = Api(SessionStore(MapSettings()).apply { this.serverUrl = url; saveTokens(api.login(email, "contract-test-1").tokens) })
        var otherCursor = otherDevice.sync(SyncRequest(0, emptyList(), emptyList(), emptyList())).cursor
        suspend fun seenByOther(sent: Trip): Trip {
            val answer = api.sync(SyncRequest(0, listOf(sent), emptyList(), emptyList()))
            assertTrue(answer.rejected.isEmpty(), "rejected: ${answer.rejected}")
            val pulled = otherDevice.sync(SyncRequest(otherCursor, emptyList(), emptyList(), emptyList()))
            otherCursor = pulled.cursor
            return pulled.trips.single().also { assertEquals(answer.trips.single(), it) }
        }
        assertEquals(true, seenByOther(kept.copy(archived = true, updatedAt = nowIso())).archived)
        val edited = seenByOther(kept.copy(title = "Из архива", archived = null, updatedAt = nowIso()))
        assertEquals("Из архива" to true, edited.title to edited.archived)
        assertEquals(false, seenByOther(edited.copy(archived = false, updatedAt = nowIso())).archived)
        // Способ не выбран — поле в ответе всё равно есть.
        val plain = trip.copy(id = newId(), travelProfile = null, updatedAt = nowIso())
        val unset = api.sync(SyncRequest(synced.cursor, listOf(plain), emptyList(), emptyList()))
        assertTrue(unset.knowsTravelProfile)
        assertEquals(null, unset.trips.first { it.id == plain.id }.travelProfile)
        api.sync(SyncRequest(0, listOf(plain.copy(deletedAt = nowIso(), updatedAt = nowIso())), emptyList(), emptyList()))
        // Второе устройство получает то же самое, а после курсора — ничего.
        assertEquals(listOf(trip.id), api.sync(SyncRequest(0, emptyList(), emptyList(), emptyList())).trips.map { it.id })
        val latest = api.sync(SyncRequest(0, emptyList(), emptyList(), emptyList())).cursor
        assertTrue(api.sync(SyncRequest(latest, emptyList(), emptyList(), emptyList())).trips.isEmpty())

        // Фотография: загрузка настоящего JPEG и заметка со ссылкой на него
        val photoUrl = api.uploadImage(sampleJpeg())
        assertTrue(photoUrl.startsWith("/media/") && photoUrl.endsWith(".jpg"), photoUrl)
        val withPhoto = note.copy(photos = listOf(photoUrl), updatedAt = nowIso())
        val resynced = api.sync(SyncRequest(synced.cursor, emptyList(), emptyList(), listOf(withPhoto)))
        assertEquals(listOf(photoUrl), resynced.notes.single().photos)
        // Изображение отдаётся только вошедшему: загрузчик картинок ходит за ним с токеном.
        assertEquals(HttpStatusCode.OK, createImageHttpClient(session, api).get(url + photoUrl).status)
        assertEquals(HttpStatusCode.Unauthorized, createHttpClient().get(url + photoUrl).status)

        // Устройство для напоминаний: регистрация и снятие с регистрации
        api.registerDevice("contract-device-token", "android", "Europe/Kaliningrad", reminderLeadMin = 30)
        api.registerDevice("contract-device-token", "android", "Europe/Moscow", reminderLeadMin = 120)
        api.unregisterDevice("contract-device-token")
        assertEquals(422, assertFailsWith<ApiException> { api.registerDevice("t", "android", "Mars/Olympus", 30) }.status)
        // Срок напоминания сервер принимает в разумных пределах.
        assertEquals(422, assertFailsWith<ApiException> { api.registerDevice("t", "android", "Europe/Moscow", 1) }.status)

        // Маршрут и рекомендации
        val start = GeoPoint(city.lat, city.lon)
        val route = api.route(RouteRequest(TravelProfile.Foot, listOf(start, GeoPoint(place.lat, place.lon))))
        assertTrue(route.geometry.coordinates.size >= 2 && route.legs.size == 1 && route.distanceM > 0)
        // Подпись источника есть у маршрута по дорогам и только у него.
        assertEquals(!route.approximate, !route.attribution.isNullOrBlank())
        val plan = api.plan(PlanRequest(start, days = 2, interests = listOf("museum"), profile = TravelProfile.Foot, pace = Pace.Normal, dayStart = LocalTime(10, 0)))
        assertEquals(listOf(0, 1), plan.days.map { it.dayIndex })
        assertTrue(plan.days.first().stops.isNotEmpty())
        assertTrue(plan.days.first().stops.first().startTime >= LocalTime(10, 0))

        // Ошибки сервера доходят с кодом и текстом
        val error = assertFailsWith<ApiException> { api.login(email, "wrong-password") }
        assertEquals(401, error.status)
        assertEquals("Invalid email or password", error.message)

        // Выход завершает вход на сервере: токен обновления больше ничего не даёт.
        assertTrue(api.refreshTokens())
        api.logout(session.refreshToken!!)
        assertFalse(api.refreshTokens())
    }

    private fun sampleJpeg(): ByteArray {
        val image = BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB)
        return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
    }
}
