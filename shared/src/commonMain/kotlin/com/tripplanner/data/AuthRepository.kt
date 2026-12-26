package com.tripplanner.data

import com.tripplanner.model.Category
import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import com.tripplanner.model.UserUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
    /** Сколько раз интересы аккаунта сохранялись на сервере с этого устройства. */
    private var interestsSaved = 0

    /**
     * @param discardUnsent пользователь согласился потерять неотправленные правки другого аккаунта,
     *   которые остались на устройстве после истёкшего входа
     * @return false — такие правки есть, а согласия не было: ничего не стёрто, вход не выполнен
     */
    suspend fun login(email: String, password: String, discardUnsent: Boolean = false): Boolean {
        val response = api.login(email.trim(), password)
        return startSession(response.user, response.tokens, discardUnsent)
    }

    /** Параметр и результат — как у [login]. */
    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        discardUnsent: Boolean = false,
    ): Boolean {
        // Новый аккаунт заведомо не прежний. Спросить нужно до запроса: после отказа
        // на сервере не должно остаться ненужного аккаунта.
        if (!discardUnsent && session.dataOwnerId != null && withContext(Dispatchers.Default) { store.mayHaveUnsent() }) {
            return false
        }
        val response = api.register(email.trim(), password, displayName.trim())
        return startSession(response.user, response.tokens, discardUnsent)
    }

    /** Интересы того, кто сейчас пользуется приложением: вошедшего — из профиля, гостя — с устройства. */
    val interests: Flow<List<String>> =
        combine(session.user, session.guestInterests) { user, guest -> user?.interests ?: guest }

    val currentInterests: List<String> get() = session.user.value?.interests ?: session.guestInterests.value

    suspend fun updateInterests(interests: List<String>) {
        val id = session.user.value?.id
        if (id == null) {
            session.saveGuestInterests(interests)
        } else {
            saveInterests(id, interests)
        }
    }

    /** Подтягивает профиль с сервера: роль или интересы могли измениться на другом устройстве. */
    suspend fun refreshProfile() {
        val id = session.user.value?.id ?: return
        val savedBefore = interestsSaved
        val profile = api.me()
        // Пока ждали ответа, интересы сохранили: в нём может быть ещё прежний список.
        val interests = if (interestsSaved == savedBefore) profile.interests else currentInterests
        saveProfile(id, profile.copy(interests = interests))
    }

    /** Результат — как у [saveProfile]. */
    private suspend fun saveInterests(id: String, interests: List<String>): Boolean {
        val profile = api.updateMe(UserUpdate(interests = interests))
        interestsSaved++
        return saveProfile(id, profile)
    }

    /**
     * Сохраняет профиль, полученный для пользователя [id]. Пока ждали ответа, он мог выйти или
     * войти в другой аккаунт: сохранённый без токенов профиль выглядел бы как истёкший вход.
     *
     * @return false — пользователь уже другой, ничего не сохранено
     */
    private fun saveProfile(id: String, profile: User): Boolean {
        if (session.user.value?.id != id) return false
        session.saveUser(profile)
        return true
    }

    /**
     * Выходит из аккаунта, сначала попробовав отправить правки.
     *
     * @param discardUnsent пользователь согласился потерять неотправленные правки
     * @return false — остались неотправленные правки: вход и данные не тронуты
     */
    suspend fun logout(discardUnsent: Boolean = false): Boolean = endSession(nextServer = null, discardUnsent)

    /**
     * Переводит приложение на другой сервер. У каждого сервера свои пользователи, каталог
     * и поездки, поэтому это выход из аккаунта, а поездки гостя стираются: их места
     * на другом сервере не существуют. Параметр и результат — как у [logout]; гостю
     * отправлять правки некуда, о потере поездок его предупреждает экран.
     */
    suspend fun switchServer(url: String, discardUnsent: Boolean = false): Boolean =
        endSession(nextServer = url, discardUnsent)

    private suspend fun endSession(nextServer: String?, discardUnsent: Boolean): Boolean {
        // Решается до синхронизации: вход может истечь во время неё, но правки аккаунта
        // от этого не становятся гостевыми.
        val discard = discardUnsent || session.user.value == null
        // Несинхронизированные правки пробуем отправить, пока токен ещё действует.
        if (!discard) sync.syncNow()
        val ended = sync.exclusive {
            // Данные стираются первыми: дальше идут запросы к серверу, и правка, сделанная
            // за это время, не пропадёт — она останется на устройстве гостю.
            if (!wipeUserData(discard)) return@exclusive false
            // Пока токен доступа ещё действует, просим сервер не слать сюда напоминания.
            push.unregister()
            // Завершаем вход и на сервере, чтобы токен обновления перестал действовать.
            // Без сети это не получится — тогда вход на сервере истечёт сам.
            session.refreshToken?.let { token -> runCatching { api.logout(token) } }
            session.saveGuestInterests(emptyList())
            // Адрес меняется до очистки сессии: экраны перечитывают данные сразу после неё
            // и должны увидеть уже новый сервер.
            if (nextServer != null) session.serverUrl = nextServer
            session.dataOwnerId = null
            session.clear()
            true
        }
        if (ended && nextServer != null) onServerChanged()
        return ended
    }

    private suspend fun startSession(user: User, tokens: TokenPair, discardUnsent: Boolean): Boolean {
        // Уход с экрана не должен прервать вход посередине: данные стёрты, а входа нет.
        val started = withContext(NonCancellable) { replaceSession(user, tokens, discardUnsent) }
        if (!started) return false
        adoptGuestInterests(user)
        sync.requestSync()
        // Если напоминания были включены на этом устройстве, подключаем их новому пользователю.
        runCatching { push.syncRegistration() }
        return true
    }

    private suspend fun replaceSession(user: User, tokens: TokenPair, discardUnsent: Boolean): Boolean {
        // Поездки гостя остаются и переносятся в аккаунт: они ни разу не отправлялись, поэтому
        // первая же синхронизация отправит их все. Остаются и поездки этого же аккаунта, если
        // вход истёк сам. Поездки другого аккаунта стираются — в чужой они попасть не должны.
        val owner = session.dataOwnerId
        if (owner != null && owner != user.id && !sync.exclusive { wipeUserData(discardUnsent) }) {
            // Токены нового входа нигде не сохранены — завершаем его и на сервере.
            runCatching { api.logout(tokens.refreshToken) }
            return false
        }
        session.saveTokens(tokens)
        session.saveUser(user)
        session.dataOwnerId = user.id
        return true
    }

    /**
     * Интересы, выбранные гостем, добавляются к интересам аккаунта. Не получилось — они
     * остаются на устройстве до следующего входа, сам вход от этого не срывается.
     */
    private suspend fun adoptGuestInterests(user: User) {
        val guest = session.guestInterests.value
        if (guest.isEmpty()) return
        val categories = runCatching { api.categories() }.getOrNull()
        // Пока ждали справочник, пользователь мог выйти: чужому аккаунту эти интересы не нужны.
        if (session.user.value?.id != user.id) return
        val merged = (user.interests + guest).distinct().withoutDeleted(categories)
        runCatching {
            // Если за время запроса вышли, выбранное на устройстве принадлежит уже новому гостю.
            val saved = merged == user.interests || saveInterests(user.id, merged)
            if (saved) session.saveGuestInterests(emptyList())
        }
    }

    /** Стирает личные данные: поездки и фотографии. Вызывается только внутри [SyncManager.exclusive]. */
    private suspend fun wipeUserData(discardUnsent: Boolean): Boolean {
        val wiped = withContext(Dispatchers.Default) { store.wipeUserData(discardUnsent) }
        if (wiped) photos.clear()
        return wiped
    }
}

/**
 * Интересы без удалённых категорий: такую сервер не примет вместе со всем списком, а снять её
 * на экране нельзя — там её уже нет.
 *
 * @param categories справочник; null — не загружен, и удалённые от остальных не отличить
 */
internal fun List<String>.withoutDeleted(categories: List<Category>?): List<String> {
    val known = categories?.map { it.slug } ?: return this
    return filter { it in known }
}
