package com.tripplanner

import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/** Перенос интересов гостя в аккаунт, когда часть категорий уже удалили. */
class GuestInterestsTest : ScreenModelTest() {
    private val update = "PATCH /users/me"

    private fun user(interests: String) = """{"id":"user-1","email":"anna@example.com","display_name":"Анна",
        "role":"user","interests":$interests}"""

    private fun env(categories: String?) = Env { call, body ->
        when {
            call == "POST /auth/login" -> HttpStatusCode.OK to
                """{"user":${user("[]")},"tokens":{"access_token":"access","refresh_token":"refresh"}}"""
            call == "GET /categories" -> categories?.let { HttpStatusCode.OK to it }
            call == update && "deleted" in body ->
                HttpStatusCode.UnprocessableEntity to """{"detail":"Unknown categories: deleted"}"""
            call == update ->
                HttpStatusCode.OK to user(body.substringAfter("\"interests\":").substringBefore("]") + "]")
            else -> null
        }
    }.apply { session.saveGuestInterests(listOf("deleted", "museum")) }

    @Test
    fun deletedCategoryDoesNotBlockTheTransfer() = runTest {
        val env = env("""[{"id":1,"slug":"museum","name":"Музеи","default_visit_min":60}]""")

        env.auth.login("anna@example.com", "password")

        assertEquals(listOf("museum"), env.session.user.value?.interests)
        assertEquals(emptyList(), env.session.guestInterests.value)
    }

    @Test
    fun nothingIsDroppedWithoutCategories() = runTest {
        val env = env(categories = null)

        env.auth.login("anna@example.com", "password")

        // Отличить удалённую не по чему: сервер отказал, выбор гостя остался на устройстве целиком.
        assertEquals(1, env.bodies(update).size)
        assertEquals(listOf("deleted", "museum"), env.session.guestInterests.value)
    }
}
