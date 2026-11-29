package com.tripplanner

import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.PushRepository
import com.tripplanner.data.PushTokenSource
import com.tripplanner.data.PushUnavailableException
import com.tripplanner.data.SessionStore
import com.tripplanner.data.createHttpClient
import com.tripplanner.model.AppJson
import com.tripplanner.model.DeviceRegistration
import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Регистрация устройства для напоминаний: что и когда приложение сообщает серверу. */
class PushRepositoryTest {
    private class Env(online: () -> Boolean = { true }, source: PushTokenSource? = PushTokenSource { "token-1" }) {
        val registered = mutableListOf<DeviceRegistration>()
        val unregistered = mutableListOf<String?>()
        val settings = MapSettings()
        val session = SessionStore(settings).apply {
            serverUrl = "http://test"
            saveTokens(TokenPair("access", "refresh"))
            saveUser(User("user-1", "a@example.com", "Анна", "user"))
        }
        private val engine = MockEngine { request ->
            if (!online()) throw IOException("offline")
            when (request.method) {
                HttpMethod.Put -> registered += AppJson.decodeFromString(
                    DeviceRegistration.serializer(), request.body.toByteArray().decodeToString(),
                )
                HttpMethod.Delete -> unregistered += request.url.parameters["token"]
            }
            respond("", HttpStatusCode.NoContent)
        }
        val push = PushRepository(Api(session, createHttpClient(engine)), session, settings).apply { tokenSource = source }
    }

    @Test
    fun enablingRegistersDeviceWithTokenAndTimeZone() = runTest {
        val env = Env()
        assertFalse(env.push.enabled.value)

        env.push.enable()

        assertTrue(env.push.enabled.value)
        val sent = env.registered.single()
        assertEquals("token-1", sent.token)
        assertEquals("android", sent.platform)
        assertTrue(sent.timezone.isNotBlank())
        // Пока срок не выбран, устройство просит напоминать за полчаса.
        assertEquals(30, sent.reminderLeadMin)
    }

    @Test
    fun chosenLeadTimeIsSentToServerAndKept() = runTest {
        var online = true
        val env = Env(online = { online })
        // Напоминания выключены — серверу сообщать нечего, срок просто запоминается.
        env.push.setLead(60)
        assertTrue(env.registered.isEmpty())

        env.push.enable()
        assertEquals(60, env.registered.single().reminderLeadMin)

        env.push.setLead(120)
        assertEquals(120, env.registered.last().reminderLeadMin)
        assertEquals(120, env.push.leadMin.value)

        // Сервер недоступен: срок остаётся прежним — тем, по которому он действительно напомнит.
        online = false
        assertFailsWith<Exception> { env.push.setLead(15) }
        assertEquals(120, env.push.leadMin.value)
        assertEquals(120, PushRepository(Api(env.session), env.session, env.settings).leadMin.value)
    }

    @Test
    fun disablingUnregistersDevice() = runTest {
        val env = Env()
        env.push.enable()

        env.push.disable()

        assertFalse(env.push.enabled.value)
        assertEquals(listOf<String?>("token-1"), env.unregistered)
        // Регистрация не повторяется, пока напоминания выключены.
        env.push.syncRegistration()
        env.push.onTokenRefreshed("token-2")
        assertEquals(1, env.registered.size)
    }

    @Test
    fun failedEnableLeavesRemindersOff() = runTest {
        val offline = Env(online = { false })
        assertFailsWith<Exception> { offline.push.enable() }
        assertFalse(offline.push.enabled.value)

        // Служба уведомлений не выдала токен — включить нельзя, и на сервер ничего не уходит.
        val noToken = Env(source = PushTokenSource { null })
        assertFailsWith<PushUnavailableException> { noToken.push.enable() }
        assertFalse(noToken.push.enabled.value)
        assertTrue(noToken.registered.isEmpty())
    }

    @Test
    fun choiceSurvivesLogoutAndIsRestoredOnNextLogin() = runTest {
        val env = Env()
        env.push.enable()

        // Выход из аккаунта: сервер забывает устройство, но выбор пользователя остаётся.
        env.push.unregister()
        env.session.clear()
        assertEquals(listOf<String?>("token-1"), env.unregistered)
        assertTrue(env.push.enabled.value)
        env.push.syncRegistration()
        assertEquals(1, env.registered.size)

        // Вход: устройство регистрируется снова без вопросов.
        env.session.saveUser(User("user-2", "b@example.com", "Борис", "user"))
        env.push.syncRegistration()
        assertEquals(2, env.registered.size)
    }

    @Test
    fun refreshedTokenIsReportedToServer() = runTest {
        val env = Env()
        env.push.enable()

        env.push.onTokenRefreshed("token-2")
        assertEquals(listOf("token-1", "token-2"), env.registered.map { it.token })

        // При отключении снимается с регистрации уже новый токен.
        env.push.disable()
        assertEquals(listOf<String?>("token-2"), env.unregistered)
    }

    @Test
    fun platformWithoutPushIsUnavailable() = runTest {
        val env = Env(source = null)
        assertFalse(env.push.available)
        env.push.syncRegistration()
        assertTrue(env.registered.isEmpty())
    }
}
