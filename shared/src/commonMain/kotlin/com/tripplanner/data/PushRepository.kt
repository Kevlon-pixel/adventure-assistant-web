package com.tripplanner.data

import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone

/** Название платформы для сервера: от него зависит, какой службой слать уведомления. */
expect val pushPlatformName: String

/**
 * Платформенная служба push-уведомлений: выдаёт токен, по которому сервер находит
 * это устройство. Задаётся приложением при старте; на платформе без push её нет.
 */
interface PushTokenSource {
    /** Токен устройства либо null, если получить его не удалось. */
    suspend fun token(): String?

    /**
     * Отзывает токен: сообщения, отправленные на него, больше не приходят, а [token] после этого
     * выдаёт новый. Бросает исключение, если отозвать не удалось.
     */
    suspend fun reset()
}

/**
 * Напоминания о событиях поездки. Само напоминание отправляет сервер; здесь устройство
 * только сообщает ему свой токен и часовой пояс — или просит больше не беспокоить.
 *
 * Токен, о котором мог узнать сервер, хранится вместе с id аккаунта, пока сервер не забудет
 * устройство либо токен не будет отозван. По этой записи видно, что осталось доделать, если
 * сервер был недоступен: напоминания выключены — снять устройство с регистрации, аккаунт
 * уже не тот — отозвать токен, потому что снять чужую регистрацию нельзя.
 */
class PushRepository(
    private val api: Api,
    private val session: SessionStore,
    private val settings: Settings = Settings(),
) {
    var tokenSource: PushTokenSource? = null

    // Регистрация, отключение и сброс токена идут по одному.
    private val mutex = Mutex()

    /** Сервер подтвердил регистрацию с тех пор, как приложение запущено. */
    private var confirmed = false

    init {
        // Регистрация, сделанная версией приложения, где аккаунт ещё не запоминался.
        val owner = session.dataOwnerId
        if (owner != null && settings.getStringOrNull(KEY_TOKEN) != null && settings.getStringOrNull(KEY_OWNER) == null) {
            settings.putString(KEY_OWNER, owner)
        }
    }

    /** Поддерживаются ли push-уведомления на этой платформе. */
    val available: Boolean get() = tokenSource != null

    /**
     * Вошёл ли пользователь. Напоминание отправляет сервер по расписанию поездки, а поездки
     * гостя на сервер не попадают — напоминать ему не о чем.
     */
    val signedIn: Boolean get() = session.user.value != null

    /**
     * Показывать ли пришедшее напоминание. Сервер мог не узнать о выходе или выключении
     * и продолжает слать; для кого сообщение, в нём самом не сказано.
     */
    val accepting: Boolean
        get() = _enabled.value && signedIn && settings.getStringOrNull(KEY_TOKEN) != null && !tokenIsForeign()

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
    suspend fun enable() = mutex.withLock {
        revokeForeignToken()
        register()
        settings.putBoolean(KEY_WANTED, true)
        _enabled.value = true
    }

    /**
     * Меняет срок напоминания. Сначала о нём узнаёт сервер: если до него не достучаться,
     * на устройстве остаётся прежний срок — тот, по которому сервер действительно напомнит.
     */
    suspend fun setLead(minutes: Int) {
        if (_enabled.value && signedIn) {
            mutex.withLock {
                revokeForeignToken()
                register(leadMin = minutes)
            }
        }
        settings.putInt(KEY_LEAD, minutes)
        _leadMin.value = minutes
    }

    /** Выключает напоминания. Без сети сервер узнает об этом позже — см. [syncPending]. */
    suspend fun disable() {
        settings.putBoolean(KEY_WANTED, false)
        _enabled.value = false
        unregister()
    }

    /**
     * Повторяет регистрацию, если напоминания включены: после входа в аккаунт и при запуске
     * приложения. Заодно сервер узнаёт новый часовой пояс, если пользователь уехал.
     */
    suspend fun syncRegistration() = settle(repeat = true)

    /**
     * Доделывает то, что не удалось без сети: регистрацию, отключение, сброс токена прежнего
     * аккаунта. Вызывается после окончания входа, при появлении сети и возврате в приложение.
     */
    suspend fun syncPending() = settle(repeat = false)

    /** Служба уведомлений выдала устройству новый токен. */
    suspend fun onTokenRefreshed(token: String) = settle(repeat = true, newToken = token)

    /**
     * Просит сервер не слать сюда напоминания: перед выходом из аккаунта или по желанию
     * пользователя. Не получилось — запись о токене остаётся, и [syncPending] попробует снова.
     */
    suspend fun unregister() = mutex.withLock { dropDevice() }

    /** @param repeat зарегистрировать снова, даже если сервер уже подтвердил регистрацию */
    private suspend fun settle(repeat: Boolean, newToken: String? = null) = mutex.withLock {
        // После сброса прежнего токена присланный вместе с ним новый мог устареть.
        val token = if (revokeForeignToken()) null else newToken
        when {
            // Проверяется под mutex: если напоминания успели включить снова, снимать уже нечего.
            !_enabled.value -> dropDevice()
            signedIn && available && (repeat || !confirmed) -> register(token)
        }
    }

    private suspend fun dropDevice() {
        val token = settings.getStringOrNull(KEY_TOKEN)
        if (token == null || tokenIsForeign()) return
        confirmed = false
        try {
            api.unregisterDevice(token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        forgetToken()
    }

    private fun tokenIsForeign(): Boolean = settings.getStringOrNull(KEY_OWNER) != session.user.value?.id

    /** Отзывает токен, который сервер знает за прежним аккаунтом. @return false — такого нет */
    private suspend fun revokeForeignToken(): Boolean {
        if (settings.getStringOrNull(KEY_TOKEN) == null || !tokenIsForeign()) return false
        confirmed = false
        (tokenSource ?: throw PushUnavailableException()).reset()
        forgetToken()
        return true
    }

    private fun forgetToken() {
        settings.remove(KEY_TOKEN)
        settings.remove(KEY_OWNER)
    }

    private suspend fun register(knownToken: String? = null, leadMin: Int = _leadMin.value) {
        val token = knownToken ?: tokenSource?.token() ?: throw PushUnavailableException()
        // Запоминается до запроса: сервер мог принять регистрацию, даже если ответ не дошёл.
        session.user.value?.let { settings.putString(KEY_OWNER, it.id) }
        settings.putString(KEY_TOKEN, token)
        confirmed = false
        api.registerDevice(token, pushPlatformName, TimeZone.currentSystemDefault().id, leadMin)
        confirmed = true
    }

    private companion object {
        const val KEY_WANTED = "push_wanted"
        const val KEY_ASKED = "push_asked"
        const val KEY_TOKEN = "push_token"
        const val KEY_OWNER = "push_token_owner"
        const val KEY_LEAD = "push_lead_min"
    }
}

/** Срок напоминания, пока пользователь не выбрал свой; он же — срок по умолчанию на сервере. */
const val DEFAULT_REMINDER_LEAD_MIN = 30

/** Сроки напоминания на выбор, минуты. */
val REMINDER_LEAD_OPTIONS = listOf(15, 30, 60, 120)

/** Служба уведомлений не выдала токен: нет сервисов Google, нет сети при первом запуске и т. п. */
class PushUnavailableException : Exception("push token unavailable")
