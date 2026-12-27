package com.tripplanner

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.ApiException
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.LocalStore
import com.tripplanner.data.SessionStore
import com.tripplanner.data.createHttpClient
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.AppJson
import com.tripplanner.model.Category
import com.tripplanner.model.CategoryCreate
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import com.tripplanner.ui.formatCoordinates
import com.tripplanner.ui.PlaceForm
import com.tripplanner.ui.popularityAbove
import com.tripplanner.ui.popularityBelow
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Управление каталогом: что приложение отправляет серверу и как реагирует на ответ. */
class CatalogManagementTest {
    private class Call(val method: HttpMethod, val path: String, val query: Map<String, String>, val body: JsonObject?, val auth: String?)

    private class Env(private val status: HttpStatusCode = HttpStatusCode.OK, private val error: String? = null) {
        val calls = mutableListOf<Call>()
        val store = LocalStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) })
        val session = SessionStore(MapSettings()).apply {
            serverUrl = "http://test"
            saveTokens(TokenPair("access", "refresh"))
            saveUser(User("user-1", "m@example.com", "Марина", "moderator"))
        }
        private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val engine = MockEngine { request ->
            val text = request.body.toByteArray().decodeToString()
            calls += Call(
                method = request.method,
                path = request.url.encodedPath.removePrefix("/api/v1"),
                query = request.url.parameters.names().associateWith { request.url.parameters[it].orEmpty() },
                body = text.takeIf { it.isNotEmpty() }?.let { AppJson.parseToJsonElement(it).jsonObject },
                auth = request.headers[HttpHeaders.Authorization],
            )
            when {
                error != null -> respond("""{"detail":"$error"}""", status, json)
                request.method == HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                request.url.encodedPath.endsWith("/places") && request.method == HttpMethod.Get ->
                    respond("""{"items":[$PLACE],"total":1}""", status, json)
                request.url.encodedPath.contains("/categories") -> respond(CATEGORY, status, json)
                else -> respond(PLACE, status, json)
            }
        }
        val catalog = CatalogRepository(store, Api(session, createHttpClient(engine)))
    }

    private val museum = Category(id = 2, slug = "museum", name = "Музеи", defaultVisitMin = 90)

    private fun draft(visitMinutes: String = "", description: String = "", imageUrl: String? = null) = PlaceForm(
        name = "  Музей янтаря ",
        category = museum,
        point = GeoPoint(54.7220, 20.5235),
        description = description,
        address = "",
        city = "Калининград",
        openingHours = "",
        website = "",
        phone = "",
        wikipediaUrl = "",
        visitMinutes = visitMinutes,
        popularity = 0.7049999f,
        imageUrl = imageUrl,
        published = false,
    ).toDraft()!!

    @Test
    fun editedPlaceIsSentWholeAndEmptyFieldsAreCleared() = runTest {
        val env = Env()

        env.catalog.savePlace("place-1", draft())

        val call = env.calls.single()
        assertEquals(HttpMethod.Patch, call.method)
        assertEquals("/places/place-1", call.path)
        assertEquals("Bearer access", call.auth)
        val body = call.body!!
        assertEquals(JsonPrimitive("Музей янтаря"), body["name"])
        assertEquals(JsonPrimitive("museum"), body["category"])
        assertEquals(JsonPrimitive("Калининград"), body["city"])
        assertEquals(JsonPrimitive(false), body["is_published"])
        assertEquals(JsonPrimitive(0.7), body["popularity"])
        // Пустое поле уходит явным null: сервер меняет только присланное, и без этого
        // стереть описание или фотографию было бы нельзя.
        for (field in listOf("description", "address", "opening_hours", "website", "phone", "wikipedia_url", "image_url")) {
            assertTrue(field in body, field)
            assertEquals(JsonNull, body[field], field)
        }
    }

    @Test
    fun visitTimeEqualToCategoryDefaultIsNotStored() {
        // Своё время на посещение хранится, только если отличается от типового для категории.
        assertEquals(45, draft(visitMinutes = "45").visitDurationMin)
        assertNull(draft(visitMinutes = "90").visitDurationMin)
        assertNull(draft(visitMinutes = "").visitDurationMin)
    }

    /** Известность меняется шагами по 5: значение не из ряда сначала встаёт на ближайшее. */
    @Test
    fun popularityMovesByStepsWithinBounds() {
        assertEquals(0.35f, popularityAbove(0.3f))
        assertEquals(0.25f, popularityBelow(0.3f))
        assertEquals(0.4f, popularityAbove(0.37f))
        assertEquals(0.35f, popularityBelow(0.37f))
        assertEquals(1f, popularityAbove(0.98f))
        assertNull(popularityAbove(1f))
        assertEquals(0f, popularityBelow(0.02f))
        assertNull(popularityBelow(0f))
    }

    @Test
    fun newPlaceIsCreatedAndSavedOnDevice() = runTest {
        val env = Env(status = HttpStatusCode.Created)
        val before = env.catalog.version.value

        val saved = env.catalog.savePlace(null, draft(description = "Музей в башне Дона", imageUrl = "/media/u/1.jpg"))

        val call = env.calls.single()
        assertEquals(HttpMethod.Post, call.method)
        assertEquals("/places", call.path)
        assertEquals(JsonPrimitive("Музей в башне Дона"), call.body!!["description"])
        assertEquals(JsonPrimitive("/media/u/1.jpg"), call.body["image_url"])
        // Место могло стоять в поездках — там оно читается из локальной базы.
        assertEquals("Музей янтаря", env.store.place(saved.id)?.name)
        // Экраны каталога узнают о правке и перечитывают выдачу.
        assertEquals(before + 1, env.catalog.version.value)
    }

    @Test
    fun moderatorListIncludesHiddenPlaces() = runTest {
        val env = Env()

        val page = env.catalog.managedSearch("янтар", listOf("museum"), limit = 30, offset = 0)

        val call = env.calls.single()
        assertEquals("true", call.query["include_unpublished"])
        assertEquals("museum", call.query["categories"])
        assertEquals("янтар", call.query["q"])
        // Без токена сервер скрытые места не отдаст.
        assertEquals("Bearer access", call.auth)
        assertFalse(page.items.single().isPublished)
    }

    @Test
    fun deletingPlaceAndCategoriesGoesToServer() = runTest {
        val env = Env()

        env.catalog.deletePlace("place-1")
        env.catalog.createCategory(CategoryCreate("lighthouse", "Маяки", 30, "nature"))
        env.catalog.deleteCategory(7)

        assertEquals(
            listOf("DELETE /places/place-1", "POST /categories", "DELETE /categories/7"),
            env.calls.map { "${it.method.value} ${it.path}" },
        )
        assertEquals(JsonPrimitive(30), env.calls[1].body!!["default_visit_min"])
        assertEquals(JsonPrimitive("nature"), env.calls[1].body!!["group"])
    }

    @Test
    fun serverRefusalIsReportedAndCatalogIsNotMarkedChanged() = runTest {
        val env = Env(status = HttpStatusCode.Forbidden, error = "Not enough permissions")
        val before = env.catalog.version.value

        val error = assertFailsWith<ApiException> { env.catalog.savePlace("place-1", draft()) }

        assertEquals(403, error.status)
        assertEquals(before, env.catalog.version.value)
    }

    @Test
    fun roleDecidesWhoSeesCatalogManagement() {
        fun user(role: String) = User("id", "a@example.com", "Анна", role)
        assertFalse(user("user").canEditCatalog)
        assertTrue(user("moderator").canEditCatalog)
        assertTrue(user("admin").canEditCatalog)
    }

    @Test
    fun coordinatesAreShownWithMeterPrecision() {
        assertEquals("54.72200, 20.52350", formatCoordinates(GeoPoint(54.7220, 20.5235)))
        assertEquals("-0.00001, 0.00000", formatCoordinates(GeoPoint(-0.00001, 0.000001)))
        assertEquals("55.00000, -3.50000", formatCoordinates(GeoPoint(54.999999, -3.5)))
    }

    private companion object {
        const val PLACE = """{"id":"place-9","name":"Музей янтаря","category":"museum","lat":54.722,"lon":20.5235,
            "visit_duration_min":90,"popularity":0.7,"images":[],"is_published":false,
            "updated_at":"2026-11-29T10:00:00Z"}"""
        const val CATEGORY = """{"id":7,"slug":"lighthouse","name":"Маяки","default_visit_min":30}"""
    }
}
