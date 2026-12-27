package com.tripplanner.data

import com.tripplanner.model.AppJson
import com.tripplanner.model.Category
import com.tripplanner.model.CategoryCreate
import com.tripplanner.model.CategoryUpdate
import com.tripplanner.model.City
import com.tripplanner.model.Destination
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.model.PlaceDraft
import com.tripplanner.model.PlacePage
import com.tripplanner.model.Route
import com.tripplanner.model.RouteRequest
import com.tripplanner.model.TravelProfile
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Места города.
 *
 * @property saved связи нет: это места, сохранённые на устройстве, сразу все подходящие
 */
data class CityPlaces(val items: List<Place>, val total: Int, val saved: Boolean = false)

/**
 * Каталог достопримечательностей и маршруты — всё, что считает сервер.
 * Ответы сохраняются на устройстве, чтобы уже виденное открывалось без сети.
 */
class CatalogRepository(
    private val store: LocalStore,
    private val api: Api,
    private val clock: Clock = Clock.System,
) {
    private val io = Dispatchers.Default

    private val _version = MutableStateFlow(0)

    /** Растёт с каждой правкой каталога: по нему экраны понимают, что выдачу пора перечитать. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Каталог сменился целиком — приложение перешло на другой сервер. */
    fun invalidate() {
        _version.value++
    }

    /** Справочник категорий; без сети — последняя сохранённая копия. */
    suspend fun categories(): List<Category> =
        cachedList(KEY_CATEGORIES, ListSerializer(Category.serializer())) { api.categories() }

    suspend fun cities(): List<City> = cachedList(KEY_CITIES, ListSerializer(City.serializer())) { api.cities() }

    /** Поиск по каталогу. Работает только с сетью; найденные места попадают в локальный кэш. */
    suspend fun search(
        query: String?,
        categories: Collection<String>,
        city: String?,
        limit: Int,
        offset: Int,
    ): PlacePage {
        val page = api.places(query, categories, city, limit, offset)
        withContext(io) { store.savePlaces(page.items) }
        return page
    }

    /**
     * Поиск в круге города [city]: его центр и радиус. По полю city у места искать нельзя — там бывает
     * район или пригород. Без сети ищет среди мест этого города, которые приложение уже показывало.
     */
    suspend fun searchCity(
        city: Destination,
        query: String,
        categories: Collection<String>,
        limit: Int,
        offset: Int,
    ): CityPlaces {
        val page = try {
            api.places(query, categories, city = null, limit = limit, offset = offset, near = city)
        } catch (e: NetworkException) {
            // Сохранённое отдаётся одной страницей: продолжать им выдачу сервера нельзя.
            if (offset > 0) throw e
            val saved = withContext(io) { savedPlaces(city) }
            if (saved.isEmpty()) throw e
            val text = query.trim()
            val found = saved.filter { place ->
                (categories.isEmpty() || place.category in categories) &&
                    (place.name.contains(text, ignoreCase = true) ||
                        place.description?.contains(text, ignoreCase = true) == true)
            }
            return CityPlaces(found, found.size, saved = true)
        }
        withContext(io) {
            store.transaction {
                store.savePlaces(page.items)
                val ids = savedIds(city) + page.items.map { it.id }
                store.putValue(cityKey(city), AppJson.encodeToString(idsSerializer, ids.distinct()))
            }
        }
        return CityPlaces(page.items, page.total)
    }

    /** Сохранённые места города в том же порядке, что у сервера: от самых известных. */
    private fun savedPlaces(city: Destination): List<Place> = savedIds(city)
        .mapNotNull(store::place)
        .filter { it.isPublished }
        .sortedWith(compareByDescending(Place::popularity).thenBy(Place::name))

    private fun savedIds(city: Destination): List<String> = store.value(cityKey(city))
        ?.let { runCatching { AppJson.decodeFromString(idsSerializer, it) }.getOrNull() }
        .orEmpty()

    private fun cityKey(city: Destination): String = KEY_CITY_PLACES + city.key

    /**
     * Места на участке карты, от самых известных; не больше [limit]. В ответе есть общее число
     * мест на участке — по нему видно, что показаны не все.
     */
    suspend fun searchArea(area: MapArea, categories: Collection<String>, limit: Int): PlacePage {
        val page = api.places(query = null, categories, city = null, limit = limit, offset = 0, area = area)
        withContext(io) { store.savePlaces(page.items) }
        return page
    }

    /** Карточка места: свежая с сервера, а без сети — сохранённая ранее. */
    suspend fun place(id: String): Place {
        val cached = withContext(io) { store.place(id) }
        return try {
            api.place(id).also { fresh -> withContext(io) { store.savePlaces(listOf(fresh)) } }
        } catch (e: NetworkException) {
            cached ?: throw e
        }
    }

    // --- Управление каталогом ---

    /** Выдача для модератора: вместе с неопубликованными местами. В локальный кэш не попадает. */
    suspend fun managedSearch(query: String?, categories: Collection<String>, limit: Int, offset: Int): PlacePage =
        api.managedPlaces(query, categories, limit, offset)

    suspend fun managedPlace(id: String): Place = api.managedPlace(id)

    /** Создаёт место (id == null) или сохраняет правку существующего. */
    suspend fun savePlace(id: String?, draft: PlaceDraft): Place {
        val saved = if (id == null) api.createPlace(draft) else api.updatePlace(id, draft)
        // Место могло стоять в поездках — там оно читается из локальной базы.
        withContext(io) { store.savePlaces(listOf(saved)) }
        _version.value++
        return saved
    }

    suspend fun deletePlace(id: String) {
        api.deletePlace(id)
        _version.value++
    }

    /** Загружает фотографию места и возвращает ссылку на неё относительно адреса сервера. */
    suspend fun uploadImage(bytes: ByteArray): String = api.uploadImage(bytes)

    suspend fun createCategory(category: CategoryCreate) = changeCategories { api.createCategory(category) }

    suspend fun updateCategory(id: Int, update: CategoryUpdate) = changeCategories { api.updateCategory(id, update) }

    suspend fun deleteCategory(id: Int) = changeCategories { api.deleteCategory(id) }

    private suspend fun changeCategories(change: suspend () -> Unit) {
        change()
        _version.value++
    }

    /**
     * Маршрут через точки по порядку. Построенный маршрут хранится на устройстве и месяц
     * показывается без обращения к серверу; более старый — только когда нет сети.
     *
     * Точек больше, чем сервер принимает за раз, — маршрут строится частями и складывается.
     */
    suspend fun route(profile: TravelProfile, points: List<GeoPoint>): Route {
        if (points.size <= MAX_ROUTE_POINTS) return routePart(profile, points)
        // Соседние части делят точку: последняя в одной — первая в следующей.
        return points.windowed(MAX_ROUTE_POINTS, step = MAX_ROUTE_POINTS - 1, partialWindows = true)
            .filter { it.size >= 2 }
            .map { routePart(profile, it) }
            .reduce(::joinRoutes)
    }

    private suspend fun routePart(profile: TravelProfile, points: List<GeoPoint>): Route {
        val key = routeKey(profile, points)
        val cached = withContext(io) { store.route(key) }
        // Отрицательный возраст — часы устройства перевели назад: срок такой записи неизвестен.
        if (cached != null && clock.now() - cached.savedAt in Duration.ZERO..ROUTE_LIFETIME) return cached.route
        val route = try {
            api.route(RouteRequest(profile, points))
        } catch (e: NetworkException) {
            return cached?.route ?: throw e
        }
        // Приближённый маршрут (сервер остался без маршрутизатора) не запоминаем:
        // в следующий раз нужен настоящий.
        if (!route.approximate) {
            withContext(io) { store.saveRoute(key, route, clock.now()) }
        }
        return route
    }

    private suspend fun <T> cachedList(
        key: String,
        serializer: kotlinx.serialization.KSerializer<List<T>>,
        fetch: suspend () -> List<T>,
    ): List<T> = try {
        fetch().also { fresh ->
            withContext(io) { store.putValue(key, AppJson.encodeToString(serializer, fresh)) }
        }
    } catch (e: NetworkException) {
        val cached = withContext(io) { store.value(key) }
            ?.let { runCatching { AppJson.decodeFromString(serializer, it) }.getOrNull() }
        cached ?: throw e
    }

    private companion object {
        const val KEY_CATEGORIES = "categories"
        const val KEY_CITIES = "cities"

        /** Начало ключа, под которым лежат id мест города, показанных приложением. */
        const val KEY_CITY_PLACES = "city_places:"

        val idsSerializer = ListSerializer(String.serializer())

        /** Сколько точек сервер принимает в одном маршруте. */
        const val MAX_ROUTE_POINTS = 50

        /** Дороги меняются: маршрут старше этого срока строится заново. */
        val ROUTE_LIFETIME = 30.days
    }
}

/** Два маршрута подряд: второй начинается там, где закончился первый. */
private fun joinRoutes(first: Route, second: Route) = first.copy(
    distanceM = first.distanceM + second.distanceM,
    durationS = first.durationS + second.durationS,
    geometry = first.geometry.copy(coordinates = first.geometry.coordinates + second.geometry.coordinates),
    legs = first.legs + second.legs,
    approximate = first.approximate || second.approximate,
    attribution = first.attribution ?: second.attribution,
)

/** Ключ кэша маршрута. Координаты округляются до ~1 м, как и на сервере. */
fun routeKey(profile: TravelProfile, points: List<GeoPoint>): String =
    profile.name + "|" + points.joinToString(";") { "${(it.lat * 1e5).roundToLong()},${(it.lon * 1e5).roundToLong()}" }
