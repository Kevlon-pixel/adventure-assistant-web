package com.tripplanner

import com.tripplanner.model.User
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

/** Ответ на сохранение интересов, пришедший после выхода или смены аккаунта, не сохраняется. */
class InterestsRaceTest : ScreenModelTest() {
    private val asked = CompletableDeferred<Unit>()
    private val answered = CompletableDeferred<Unit>()

    private fun user(id: String, interests: String) =
        """{"id":"$id","email":"$id@example.com","display_name":"Анна","role":"user","interests":[$interests]}"""

    /** Сервер, который отвечает на сохранение интересов, только когда разрешит тест. */
    private val env by lazy {
        Env { call, _ ->
            when (call) {
                "PATCH /users/me" -> {
                    asked.complete(Unit)
                    answered.await()
                    HttpStatusCode.OK to user("user-1", "\"museum\"")
                }
                "POST /auth/login" -> HttpStatusCode.OK to
                    """{"user":${user("user-1", "")},"tokens":{"access_token":"a","refresh_token":"r"}}"""
                else -> null
            }
        }
    }

    @Test
    fun choiceAnsweredAfterLogoutDoesNotBringTheUserBack() = runTest {
        env.signIn()
        val update = async { env.auth.updateInterests(listOf("museum")) }
        asked.await()
        env.session.clear()
        answered.complete(Unit)
        update.await()

        assertNull(env.session.user.value)
    }

    @Test
    fun choiceAnsweredAfterAccountSwitchDoesNotReplaceTheNewUser() = runTest {
        env.signIn()
        val update = async { env.auth.updateInterests(listOf("museum")) }
        asked.await()
        env.session.saveUser(User("user-2", "b@example.com", "Борис", "user", listOf("park")))
        answered.complete(Unit)
        update.await()

        assertEquals("user-2" to listOf("park"), env.session.user.value?.let { it.id to it.interests })
    }

    @Test
    fun guestInterestsChosenAfterLogoutSurviveTheLateAnswer() = runTest {
        env.session.saveGuestInterests(listOf("museum"))
        val login = async { env.auth.login("a@example.com", "password") }
        asked.await()
        env.session.clear()
        env.session.saveGuestInterests(listOf("food"))
        answered.complete(Unit)
        login.await()

        assertNull(env.session.user.value)
        assertEquals(listOf("food"), env.session.guestInterests.value)
    }

    @Test
    fun guestInterestsAreStillAddedToTheAccount() = runTest {
        env.session.saveGuestInterests(listOf("museum"))
        answered.complete(Unit)
        env.auth.login("a@example.com", "password")

        assertEquals(listOf("museum"), env.session.user.value?.interests)
        assertEquals(emptyList(), env.session.guestInterests.value)
    }
}
