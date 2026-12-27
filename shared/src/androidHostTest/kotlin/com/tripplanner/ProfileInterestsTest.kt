package com.tripplanner

import androidx.lifecycle.viewModelScope
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.MapPreferences
import com.tripplanner.model.User
import com.tripplanner.res.Res
import com.tripplanner.res.error_no_connection
import com.tripplanner.ui.ProfileViewModel
import com.tripplanner.ui.base.uiText
import io.ktor.http.HttpStatusCode
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Интересы в профиле: быстрый выбор, сбой сохранения, удалённые категории. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileInterestsTest : ScreenModelTest() {
    private val ok = HttpStatusCode.OK
    private val update = "PATCH /users/me"

    private fun categories(vararg slugs: String) = slugs.withIndex().joinToString(",", "[", "]") { (index, slug) ->
        """{"id":$index,"slug":"$slug","name":"$slug","default_visit_min":60}"""
    }

    /** Ответ сервера на сохранение интересов: профиль с тем списком, который пришёл. */
    private fun saved(body: String) = ok to """{"id":"user-1","email":"anna@example.com","display_name":"Анна",
        "role":"user","interests":${body.substringAfter("\"interests\":").substringBefore("]")}]}"""

    private fun Env.model() =
        ProfileViewModel(auth, catalog, push, MapPreferences(MapSettings()), session, trips).tracked()

    /** Последняя запущенная моделью задача: сразу после нажатия — сохранение интересов. */
    private fun ProfileViewModel.lastJob() = viewModelScope.coroutineContext.job.children.last()

    @Test
    fun choiceMadeDuringTheRequestIsSentAfterIt() = runTest(dispatcher) {
        val firstAsked = CompletableDeferred<Unit>()
        val firstAnswer = CompletableDeferred<Unit>()
        val running = AtomicInteger()
        val parallel = AtomicInteger()
        val env = Env { call, body ->
            when (call) {
                "GET /categories" -> ok to categories("museum", "park", "food")
                update -> {
                    val now = running.incrementAndGet()
                    parallel.updateAndGet { maxOf(it, now) }
                    if (firstAsked.complete(Unit)) firstAnswer.await()
                    running.decrementAndGet()
                    saved(body)
                }
                else -> null
            }
        }.apply { signIn() }
        val model = env.model()
        model.await { it.categories.value != null }

        model.toggleInterest("museum")
        val saving = model.lastJob()
        firstAsked.await()
        model.toggleInterest("park")
        model.toggleInterest("food")
        runCurrent()
        // Выбор виден сразу, не дожидаясь сервера.
        assertEquals(listOf("museum", "park", "food"), model.state.value.interests)
        firstAnswer.complete(Unit)
        saving.join()

        // Второй запрос ушёл после первого и сразу с последним выбором.
        assertEquals(1, parallel.get())
        assertEquals(2, env.bodies(update).size)
        assertEquals(listOf("museum", "park", "food"), env.session.user.value?.interests)
        assertEquals(listOf("museum", "park", "food"), model.state.value.interests)
        assertNull(model.state.value.message)
    }

    @Test
    fun unsavedChoiceIsNotGivenToTheNextUser() = runTest(dispatcher) {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val env = Env { call, body ->
            when (call) {
                "GET /categories" -> ok to categories("museum", "park", "food")
                update -> {
                    asked.complete(Unit)
                    answer.await()
                    saved(body)
                }
                else -> null
            }
        }.apply { signIn() }
        val model = env.model()
        model.await { it.categories.value != null }

        model.toggleInterest("museum")
        val saving = model.lastJob()
        asked.await()
        model.toggleInterest("park")
        env.session.saveUser(User("user-2", "boris@example.com", "Борис", "user", listOf("food")))
        model.await { it.user?.id == "user-2" }
        assertEquals(listOf("food"), model.state.value.interests)
        answer.complete(Unit)
        saving.join()

        assertEquals(1, env.bodies(update).size)
        assertEquals(listOf("food"), env.session.user.value?.interests)
        assertEquals(listOf("food"), model.state.value.interests)
    }

    @Test
    fun profileRequestedBeforeTheChoiceDoesNotUndoIt() = runTest(dispatcher) {
        val profileAsked = CompletableDeferred<Unit>()
        val profileAnswer = CompletableDeferred<Unit>()
        val env = Env { call, body ->
            when (call) {
                "GET /categories" -> ok to categories("museum", "park", "food")
                "GET /users/me" -> {
                    profileAsked.complete(Unit)
                    profileAnswer.await()
                    ok to """{"id":"user-1","email":"anna@example.com","display_name":"Анна","role":"moderator",
                        "interests":["museum"]}"""
                }
                update -> saved(body)
                else -> null
            }
        }.apply { signIn(listOf("museum")) }
        val model = env.model()
        model.await { it.categories.value != null }
        profileAsked.await()

        model.toggleInterest("park")
        model.lastJob().join()
        profileAnswer.complete(Unit)

        // Роль из опоздавшего ответа верна, а интересы в нём — прежние.
        assertEquals(listOf("museum", "park"), model.await { it.user?.role == "moderator" }.user?.interests)
        runCurrent()
        model.toggleInterest("food")
        model.lastJob().join()
        assertEquals(listOf("museum", "park", "food"), env.session.user.value?.interests)
    }

    @Test
    fun failedChoiceReturnsToTheRealInterests() = runTest(dispatcher) {
        val env = Env { call, _ -> if (call == "GET /categories") ok to categories("museum", "park") else null }
            .apply { signIn(listOf("museum")) }
        val model = env.model()
        model.await { it.categories.value != null }

        model.toggleInterest("park")
        assertEquals(listOf("museum", "park"), model.state.value.interests)

        val failed = model.await { it.message != null }
        assertEquals(uiText(Res.string.error_no_connection), failed.message)
        assertEquals(listOf("museum"), failed.interests)
    }

    @Test
    fun deletedCategoryDoesNotBlockSaving() = runTest(dispatcher) {
        val env = Env { call, body ->
            when {
                call == "GET /categories" -> ok to categories("museum", "park")
                call == update && "deleted" in body ->
                    HttpStatusCode.UnprocessableEntity to """{"detail":"Unknown categories: deleted"}"""
                call == update -> saved(body)
                else -> null
            }
        }.apply { signIn(listOf("deleted", "museum")) }
        val model = env.model()
        model.await { it.categories.value != null }

        model.toggleInterest("park")

        assertEquals(listOf("museum", "park"), env.session.user.first { "park" in it!!.interests }!!.interests)
    }

    @Test
    fun nothingIsDroppedWhileCategoriesAreNotLoaded() = runTest(dispatcher) {
        val env = Env { call, body -> if (call == update) saved(body) else null }
            .apply { signIn(listOf("rare", "museum")) }
        val model = env.model()
        model.await { it.categories.error != null }

        model.toggleInterest("park")

        assertEquals(listOf("rare", "museum", "park"), env.session.user.first { it!!.interests.size == 3 }!!.interests)
    }

    @Test
    fun categoryDeletedMeanwhileIsDroppedOnTheNextTry() = runTest(dispatcher) {
        var known = listOf("museum", "park", "food")
        val env = Env { call, body ->
            when {
                call == "GET /categories" -> ok to categories(*known.toTypedArray())
                call == update && "museum" in body && "museum" !in known ->
                    HttpStatusCode.UnprocessableEntity to """{"detail":"Unknown categories: museum"}"""
                call == update -> saved(body)
                else -> null
            }
        }.apply { signIn(listOf("museum")) }
        val model = env.model()
        model.await { it.categories.value != null }
        known = listOf("park", "food")

        model.toggleInterest("park")
        model.await { it.message != null }
        model.await { it.categories.value?.size == 2 }
        model.toggleInterest("park")

        assertEquals(listOf("park"), env.session.user.first { "park" in it!!.interests }!!.interests)
    }
}
