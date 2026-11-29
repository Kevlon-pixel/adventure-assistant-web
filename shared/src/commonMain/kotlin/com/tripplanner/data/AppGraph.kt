package com.tripplanner.data

import com.tripplanner.model.User
import com.tripplanner.model.UserUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Граф зависимостей приложения: все долгоживущие объекты создаются здесь один раз.
 * Экраны получают их через [AppGraph.instance].
 */
class AppGraph {
    // Задачи приложения не привязаны к экрану: синхронизация должна доработать,
    // даже если пользователь уже ушёл с экрана, где сделал правку.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val session = SessionStore()
    val store = LocalStore(createSqlDriver())
    val api = Api(session)
    val photos: PhotoStore = FilePhotoStore()
    val sync = SyncManager(store, api, session, photos, scope)
    val trips = TripRepository(store, sync, photos)
    val catalog = CatalogRepository(store, api)
    val push = PushRepository(api, session)
    val auth = AuthRepository(session, api, store, sync, photos, push)
    val admin = AdminRepository(api, session)
    val offlineMaps = OfflineMaps()

    init {
        offlineMaps.configure()
        // Сохранённая карта живёт, пока на устройстве есть её поездка. Поездку могут удалить
        // здесь, на другом устройстве или выходом из аккаунта — во всех случаях она пропадает
        // из базы, и следом стирается её карта.
        scope.launch {
            trips.observeTrips().map { list -> list.map { it.trip.id }.toSet() }.distinctUntilChanged()
                .collect { ids -> runCatching { offlineMaps.retainOnly(ids) } }
        }
    }

    companion object {
        val instance: AppGraph by lazy { AppGraph() }
    }
}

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
        wipeUserData()
        // Адрес меняется до очистки сессии: экран входа появляется сразу после неё
        // и должен увидеть уже новый сервер.
        if (nextServer != null) session.serverUrl = nextServer
        session.clear()
    }

    private suspend fun startSession(user: User, tokens: com.tripplanner.model.TokenPair) {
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
