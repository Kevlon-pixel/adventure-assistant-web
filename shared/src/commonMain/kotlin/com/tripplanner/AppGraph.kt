package com.tripplanner

import com.tripplanner.data.AdminRepository
import com.tripplanner.data.Api
import com.tripplanner.data.AreaRepository
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.DestinationRepository
import com.tripplanner.data.FilePhotoStore
import com.tripplanner.data.LocalStore
import com.tripplanner.data.MapPreferences
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.PushRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.data.createSqlDriver
import com.tripplanner.map.MapLibreOfflineMaps
import com.tripplanner.map.configureMapEngine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
    val trips = TripRepository(store, sync)
    val catalog = CatalogRepository(store, api)
    val destinations = DestinationRepository(api)
    val areas = AreaRepository(api)
    val push = PushRepository(api, session)
    val auth = AuthRepository(session, api, store, sync, photos, push, onServerChanged = catalog::invalidate)
    val admin = AdminRepository(api, session)
    val offlineMaps: OfflineMaps = MapLibreOfflineMaps()
    val mapPreferences = MapPreferences()

    init {
        // До первого показа карты: после создания движка его настройки уже не изменить.
        configureMapEngine()
        // Сохранённая карта живёт, пока на устройстве есть её поездка. Поездку могут удалить
        // здесь, на другом устройстве или выходом из аккаунта — во всех случаях она пропадает
        // из базы, и следом стирается её карта.
        scope.launch {
            trips.observeTrips().map { list -> list.map { it.trip.id }.toSet() }.distinctUntilChanged()
                .collect { ids -> runCatching { offlineMaps.retainOnly(ids) } }
        }
        // Вход закончился — сам или выходом: напоминания прежнего аккаунта приходить не должны.
        scope.launch {
            session.user.collect { user -> if (user == null) runCatching { push.syncPending() } }
        }
    }

    /** Доделывает отложенное: приложение вернулось на экран или появилась сеть. */
    fun syncPending() {
        sync.syncPending()
        scope.launch { runCatching { push.syncPending() } }
    }

    companion object {
        val instance: AppGraph by lazy { AppGraph() }
    }
}
