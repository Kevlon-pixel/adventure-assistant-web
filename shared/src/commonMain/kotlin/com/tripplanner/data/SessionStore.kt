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
 */
class SessionStore(private val settings: Settings = Settings()) {
    private val _user = MutableStateFlow(loadUser())
    val user: StateFlow<User?> = _user.asStateFlow()

    var serverUrl: String
        get() = settings.getStringOrNull(KEY_SERVER) ?: defaultServerUrl
        set(value) = settings.putString(KEY_SERVER, value.trim().trimEnd('/'))

    val accessToken: String? get() = settings.getStringOrNull(KEY_ACCESS)
    val refreshToken: String? get() = settings.getStringOrNull(KEY_REFRESH)

    fun saveTokens(tokens: TokenPair) {
        settings.putString(KEY_ACCESS, tokens.accessToken)
        settings.putString(KEY_REFRESH, tokens.refreshToken)
    }

    fun saveUser(user: User) {
        settings.putString(KEY_USER, AppJson.encodeToString(User.serializer(), user))
        _user.value = user
    }

    fun clear() {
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
    }
}
