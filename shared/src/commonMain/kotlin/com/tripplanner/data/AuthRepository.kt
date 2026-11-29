package com.tripplanner.data

import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import com.tripplanner.model.UserUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/**
 * Вход, выход и профиль: всё, что меняет сессию пользователя.
 *
 * Входить необязательно: без входа приложением пользуется гость, его поездки и интересы
 * лежат только на устройстве. Вход переносит накопленное в аккаунт, выход возвращает
 * устройство в гостевой режим с пустыми данными.
 */
class AuthRepository(
    private val session: SessionStore,
    private val api: Api,
    private val store: LocalStore,
    private val sync: SyncManager,
    private val photos: PhotoStore,
    private val push: PushRepository,
    // Каталог у каждого сервера свой: после смены адреса экраны должны перечитать его.
    private val onServerChanged: () -> Unit = {},
) {
    suspend fun login(email: String, password: String) {
        val response = api.login(email.trim(), password)
        startSession(response.user, response.tokens)
    }

    suspend fun register(email: String, password: String, displayName: String) {
        val response = api.register(email.trim(), password, displayName.trim())
        startSession(response.user, response.tokens)
    }

    /** Интересы того, кто сейчас пользуется приложением: вошедшего — из профиля, гостя — с устройства. */
    val interests: Flow<List<String>> =
        combine(session.user, session.guestInterests) { user, guest -> user?.interests ?: guest }

    val currentInterests: List<String> get() = session.user.value?.interests ?: session.guestInterests.value

    suspend fun updateInterests(interests: List<String>) {
        if (session.user.value == null) {
            session.saveGuestInterests(interests)
        } else {
            session.saveUser(api.updateMe(UserUpdate(interests = interests)))
        }
    }

    /** Подтягивает профиль с сервера: роль или интересы могли измениться на другом устройстве. */
    suspend fun refreshProfile() {
        session.saveUser(api.me())
    }

    suspend fun logout() = endSession(nextServer = null)

    /**
     * Переводит приложение на другой сервер. У каждого сервера свои пользователи, каталог
     * и поездки, поэтому это выход из аккаунта, а поездки гостя стираются: их места
     * на другом сервере не существуют.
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
        session.saveGuestInterests(emptyList())
        // Адрес меняется до очистки сессии: экраны перечитывают данные сразу после неё
        // и должны увидеть уже новый сервер.
        if (nextServer != null) session.serverUrl = nextServer
        session.clear()
        if (nextServer != null) onServerChanged()
    }

    private suspend fun startSession(user: User, tokens: TokenPair) {
        // Поездки гостя остаются и переносятся в аккаунт: они ни разу не отправлялись, поэтому
        // первая же синхронизация отправит их все. Остаются и поездки этого же аккаунта, если
        // вход истёк сам. Поездки другого аккаунта стираются — в чужой они попасть не должны.
        val owner = session.dataOwnerId
        if (owner != null && owner != user.id) wipeUserData()
        session.saveTokens(tokens)
        session.saveUser(user)
        session.dataOwnerId = user.id
        adoptGuestInterests(user)
        sync.requestSync()
        // Если напоминания были включены на этом устройстве, подключаем их новому пользователю.
        runCatching { push.syncRegistration() }
    }

    /**
     * Интересы, выбранные гостем, добавляются к интересам аккаунта. Не получилось — они
     * остаются на устройстве до следующего входа, сам вход от этого не срывается.
     */
    private suspend fun adoptGuestInterests(user: User) {
        val guest = session.guestInterests.value
        if (guest.isEmpty()) return
        val merged = (user.interests + guest).distinct()
        runCatching {
            if (merged != user.interests) session.saveUser(api.updateMe(UserUpdate(interests = merged)))
            session.saveGuestInterests(emptyList())
        }
    }

    /** Стирает личные данные: поездки и ещё не загруженные фотографии. Устройство снова ничьё. */
    private suspend fun wipeUserData() {
        withContext(Dispatchers.Default) { store.wipeUserData() }
        photos.clear()
        session.dataOwnerId = null
    }
}
