package com.tripplanner.data

import com.russhwolf.settings.Settings
import com.tripplanner.model.AppJson
import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Адрес сервера по умолчанию зависит от платформы: из эмулятора Android компьютер виден иначе. */
expect val defaultServerUrl: String

/**
 * Сессия пользователя: адрес сервера, токены и профиль. Хранится в настройках устройства,
 * поэтому вход переживает перезапуск приложения и работает без сети.
 *
 * Входить необязательно. Без входа [user] равен null — это гость: его поездки и интересы
 * лежат только на устройстве.
 */
class SessionStore(private val settings: Settings = Settings()) {
    private val _user = MutableStateFlow(loadUser())
    val user: StateFlow<User?> = _user.asStateFlow()

    init {
        // Вход, сделанный версией приложения, где владелец данных ещё не запоминался.
        val signedIn = _user.value
        if (signedIn != null && settings.getStringOrNull(KEY_DATA_OWNER) == null) {
            settings.putString(KEY_DATA_OWNER, signedIn.id)
        }
    }

    var serverUrl: String
        get() = settings.getStringOrNull(KEY_SERVER) ?: defaultServerUrl
        set(value) = settings.putString(KEY_SERVER, value.trim().trimEnd('/'))

    /**
     * Чьи поездки лежат на устройстве: id аккаунта либо null — гостя. Отличается от [user],
     * когда вход истёк сам: пользователя уже нет, а его поездки ещё на устройстве.
     */
    var dataOwnerId: String?
        get() = settings.getStringOrNull(KEY_DATA_OWNER)
        set(value) = if (value == null) settings.remove(KEY_DATA_OWNER) else settings.putString(KEY_DATA_OWNER, value)

    private val _guestInterests = MutableStateFlow(
        settings.getStringOrNull(KEY_GUEST_INTERESTS)?.split(',')?.filter { it.isNotEmpty() }.orEmpty(),
    )

    /** Интересы гостя — slug'и категорий. У вошедшего интересы хранит профиль на сервере. */
    val guestInterests: StateFlow<List<String>> = _guestInterests.asStateFlow()

    fun saveGuestInterests(interests: List<String>) {
        if (interests.isEmpty()) {
            settings.remove(KEY_GUEST_INTERESTS)
        } else {
            settings.putString(KEY_GUEST_INTERESTS, interests.joinToString(","))
        }
        _guestInterests.value = interests
    }

    val accessToken: String? get() = settings.getStringOrNull(KEY_ACCESS)
    val refreshToken: String? get() = settings.getStringOrNull(KEY_REFRESH)

    private val _expired = MutableStateFlow(settings.getBoolean(KEY_EXPIRED, false))

    /** Вход закончился не по воле пользователя, и он об этом ещё не знает. */
    val expired: StateFlow<Boolean> = _expired.asStateFlow()

    fun saveTokens(tokens: TokenPair) {
        settings.putString(KEY_ACCESS, tokens.accessToken)
        settings.putString(KEY_REFRESH, tokens.refreshToken)
        expiredShown()
    }

    fun saveUser(user: User) {
        settings.putString(KEY_USER, AppJson.encodeToString(User.serializer(), user))
        _user.value = user
    }

    /** Сервер больше не признаёт этот вход. Поездки аккаунта остаются на устройстве. */
    fun expire() {
        clear()
        settings.putBoolean(KEY_EXPIRED, true)
        _expired.value = true
    }

    /** Пользователь узнал, что вход закончился. */
    fun expiredShown() {
        settings.remove(KEY_EXPIRED)
        _expired.value = false
    }

    fun clear() {
        expiredShown()
        settings.remove(KEY_ACCESS)
        settings.remove(KEY_REFRESH)
        settings.remove(KEY_USER)
        _user.value = null
    }

    private fun loadUser(): User? {
        val raw = settings.getStringOrNull(KEY_USER) ?: return null
        // Формат профиля мог измениться после обновления приложения — тогда просим войти заново.
        return runCatching { AppJson.decodeFromString(User.serializer(), raw) }.getOrNull()
    }

    private companion object {
        const val KEY_SERVER = "server_url"
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
        const val KEY_USER = "user"
        const val KEY_EXPIRED = "session_expired"
        const val KEY_DATA_OWNER = "data_owner"
        const val KEY_GUEST_INTERESTS = "guest_interests"
    }
}
