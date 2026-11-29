package com.tripplanner.data

import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import com.tripplanner.model.UserUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Вход, выход и профиль: всё, что меняет сессию пользователя. */
class AuthRepository(
    private val session: SessionStore,
    private val api: Api,
    private val store: LocalStore,
    private val sync: SyncManager,
    private val photos: PhotoStore,
    private val push: PushRepository,
) {
    suspend fun login(email: String, password: String) {
        val response = api.login(email.trim(), password)
        startSession(response.user, response.tokens)
    }

    suspend fun register(email: String, password: String, displayName: String) {
        val response = api.register(email.trim(), password, displayName.trim())
        startSession(response.user, response.tokens)
    }

    suspend fun updateInterests(interests: List<String>) {
        session.saveUser(api.updateMe(UserUpdate(interests = interests)))
    }

    /** Подтягивает профиль с сервера: роль или интересы могли измениться на другом устройстве. */
    suspend fun refreshProfile() {
        session.saveUser(api.me())
    }

    suspend fun logout() = endSession(nextServer = null)

    /**
     * Переводит приложение на другой сервер. У каждого сервера свои пользователи и
     * поездки, поэтому это выход из аккаунта: дальше — вход уже на новом сервере.
     */
    suspend fun switchServer(url: String) = endSession(nextServer = url)

    private suspend fun endSession(nextServer: String?) {
        // Несинхронизированные правки пробуем отправить, пока токен ещё действует.
        sync.syncNow()
        // Пока токен доступа ещё действует, просим сервер не слать сюда напоминания.
        push.unregister()
        // Завершаем вход и на сервере, чтобы токен обновления перестал действовать.
        // Без сети это не получится — тогда вход на сервере истечёт сам.
        session.refreshToken?.let { token -> runCatching { api.logout(token) } }
        wipeUserData()
        // Адрес меняется до очистки сессии: экран входа появляется сразу после неё
        // и должен увидеть уже новый сервер.
        if (nextServer != null) session.serverUrl = nextServer
        session.clear()
    }

    private suspend fun startSession(user: User, tokens: TokenPair) {
        // На устройстве могли остаться поездки предыдущего аккаунта.
        wipeUserData()
        session.saveTokens(tokens)
        session.saveUser(user)
        sync.requestSync()
        // Если напоминания были включены на этом устройстве, подключаем их новому пользователю.
        runCatching { push.syncRegistration() }
    }

    /** Стирает личные данные: поездки и ещё не загруженные фотографии. */
    private suspend fun wipeUserData() {
        withContext(Dispatchers.Default) { store.wipeUserData() }
        photos.clear()
    }
}
