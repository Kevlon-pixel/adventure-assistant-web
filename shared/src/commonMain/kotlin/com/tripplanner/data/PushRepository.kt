package com.tripplanner.data

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.TimeZone

/** Название платформы для сервера: от него зависит, какой службой слать уведомления. */
expect val pushPlatformName: String

/**
 * Платформенная служба push-уведомлений: выдаёт токен, по которому сервер находит
 * это устройство. Задаётся приложением при старте; на платформе без push её нет.
 */
fun interface PushTokenSource {
    /** Токен устройства либо null, если получить его не удалось. */
    suspend fun token(): String?
}

/**
 * Напоминания о событиях поездки. Само напоминание отправляет сервер; здесь устройство
 * только сообщает ему свой токен и часовой пояс — или просит больше не беспокоить.
 */
class PushRepository(
    private val api: Api,
    private val session: SessionStore,
    private val settings: Settings = Settings(),
) {
    var tokenSource: PushTokenSource? = null

    /** Поддерживаются ли push-уведомления на этой платформе. */
    val available: Boolean get() = tokenSource != null

    /**
     * Вошёл ли пользователь. Напоминание отправляет сервер по расписанию поездки, а поездки
     * гостя на сервер не попадают — напоминать ему не о чем.
     */
    val signedIn: Boolean get() = session.user.value != null

    // Желание пользователя получать напоминания на этом устройстве. Оно переживает выход
    // из аккаунта: после следующего входа устройство регистрируется снова.
    private val _enabled = MutableStateFlow(settings.getBoolean(KEY_WANTED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _leadMin = MutableStateFlow(settings.getInt(KEY_LEAD, DEFAULT_REMINDER_LEAD_MIN))

    /** За сколько минут до начала пункта приходит напоминание на это устройство. */
    val leadMin: StateFlow<Int> = _leadMin.asStateFlow()

    /** Спрашивали ли уже пользователя, хочет ли он получать напоминания. */
    var asked: Boolean
        get() = settings.getBoolean(KEY_ASKED, false)
        set(value) = settings.putBoolean(KEY_ASKED, value)

    /** Включает напоминания. Бросает исключение, если сервер недоступен или токен не получен. */
    suspend fun enable() {
        register()
        settings.putBoolean(KEY_WANTED, true)
        _enabled.value = true
    }

    /**
     * Меняет срок напоминания. Сначала о нём узнаёт сервер: если до него не достучаться,
     * на устройстве остаётся прежний срок — тот, по которому сервер действительно напомнит.
     */
    suspend fun setLead(minutes: Int) {
        if (_enabled.value && signedIn) register(leadMin = minutes)
        settings.putInt(KEY_LEAD, minutes)
        _leadMin.value = minutes
    }

    suspend fun disable() {
        settings.putBoolean(KEY_WANTED, false)
        _enabled.value = false
        unregister()
    }

    /**
     * Повторяет регистрацию, если напоминания включены: после входа в аккаунт и при запуске
     * приложения. Заодно сервер узнаёт новый часовой пояс, если пользователь уехал.
     */
    suspend fun syncRegistration() {
        if (_enabled.value && session.user.value != null && available) register()
    }

    /** Служба уведомлений выдала устройству новый токен. */
    suspend fun onTokenRefreshed(token: String) {
        if (_enabled.value && session.user.value != null) register(token)
    }

    /** Перед выходом из аккаунта: сервер перестаёт слать сюда напоминания прежнего пользователя. */
    suspend fun unregister() {
        val token = settings.getStringOrNull(KEY_TOKEN) ?: return
        // Сети может не быть — тогда сервер сам забудет устройство, когда токен перестанет действовать
        // либо когда на нём войдёт другой пользователь.
        runCatching { api.unregisterDevice(token) }
        settings.remove(KEY_TOKEN)
    }

    private suspend fun register(knownToken: String? = null, leadMin: Int = _leadMin.value) {
        val token = knownToken ?: tokenSource?.token() ?: throw PushUnavailableException()
        api.registerDevice(token, pushPlatformName, TimeZone.currentSystemDefault().id, leadMin)
        settings.putString(KEY_TOKEN, token)
    }

    private companion object {
        const val KEY_WANTED = "push_wanted"
        const val KEY_ASKED = "push_asked"
        const val KEY_TOKEN = "push_token"
        const val KEY_LEAD = "push_lead_min"
    }
}

/** Срок напоминания, пока пользователь не выбрал свой; он же — срок по умолчанию на сервере. */
const val DEFAULT_REMINDER_LEAD_MIN = 30

/** Сроки напоминания на выбор, минуты. */
val REMINDER_LEAD_OPTIONS = listOf(15, 30, 60, 120)

/** Служба уведомлений не выдала токен: нет сервисов Google, нет сети при первом запуске и т. п. */
class PushUnavailableException : Exception("push token unavailable")
