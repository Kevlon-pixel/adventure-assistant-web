package com.tripplanner.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer

/**
 * Единые настройки JSON для сети и локального кэша. Сервер отдаёт поля в snake_case,
 * в Kotlin они в camelCase — преобразование делает стратегия именования.
 * Даты и время передаются строками в формате ISO 8601 и разбираются там, где нужны.
 */
val AppJson = Json {
    ignoreUnknownKeys = true
    namingStrategy = JsonNamingStrategy.SnakeCase
    explicitNulls = false
    encodeDefaults = true
}

/**
 * JSON для правок каталога: пустые поля передаются явным null. Сервер меняет только те
 * поля, что пришли в запросе, — без явного null очистить поле было бы нельзя.
 */
val EditJson = Json(AppJson) { explicitNulls = true }

/** Роли пользователей. [code] — как роль называет сервер. */
enum class UserRole(val code: String) {
    User("user"),
    Moderator("moderator"),
    Admin("admin"),
}

// --- Пользователь ---

@Serializable
data class User(
    val id: String,
    val email: String,
    val displayName: String,
    val role: String,
    val interests: List<String> = emptyList(),
) {
    /** Роль, если приложение её знает: сервер может завести роль, о которой эта сборка не слышала. */
    val knownRole: UserRole? get() = UserRole.entries.firstOrNull { it.code == role }

    /** Править каталог сервер разрешает модератору и администратору. */
    val canEditCatalog: Boolean get() = knownRole == UserRole.Moderator || knownRole == UserRole.Admin

    val isAdmin: Boolean get() = knownRole == UserRole.Admin
}

@Serializable
data class RoleUpdate(val role: String)

@Serializable
data class TokenPair(val accessToken: String, val refreshToken: String)

@Serializable
data class AuthResponse(val user: User, val tokens: TokenPair)

@Serializable
data class LoginRequest(val email: String, val password: String)

@Serializable
data class RegisterRequest(val email: String, val password: String, val displayName: String)

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class UserUpdate(val displayName: String? = null, val interests: List<String>? = null)

// --- Каталог ---

/** Группы категорий: длинный список приложение показывает частями. [code] — как группу называет сервер. */
enum class CategoryGroup(val code: String) {
    City("city"),
    Culture("culture"),
    Nature("nature"),
    Other("other"),
}

/** @property group код группы; сервер может завести группу, о которой эта сборка не слышала */
@Serializable
data class Category(
    val id: Int,
    val slug: String,
    val name: String,
    val defaultVisitMin: Int,
    val group: String = CategoryGroup.Other.code,
) {
    /** Группа, если приложение её знает; незнакомая показывается в «Другом». */
    val knownGroup: CategoryGroup
        get() = CategoryGroup.entries.firstOrNull { it.code == group } ?: CategoryGroup.Other
}

/** Категории по группам, в порядке групп; пустые группы пропускаются. Порядок внутри группы — как у сервера. */
fun List<Category>.byGroup(): List<Pair<CategoryGroup, List<Category>>> =
    CategoryGroup.entries.mapNotNull { group ->
        filter { it.knownGroup == group }.takeIf { it.isNotEmpty() }?.let { group to it }
    }

/**
 * Направление поездки — населённый пункт из справочника мира. [id] равен null, если в справочнике
 * такого нет: пользователь назвал точку на карте сам.
 *
 * @property radiusKm как далеко от центра искать места этого города
 */
@Serializable
data class Destination(
    val id: Int? = null,
    val name: String,
    val region: String? = null,
    val countryCode: String? = null,
    val country: String? = null,
    val lat: Double,
    val lon: Double,
    val population: Int? = null,
    val radiusKm: Double,
) {
    val point: GeoPoint get() = GeoPoint(lat, lon)

    /** Отличает направления друг от друга: у точки, названной пользователем, id нет. */
    val key: String get() = id?.toString() ?: "$name@$lat,$lon"
}

/**
 * Страна, в которой выбирают города.
 *
 * @property lat вместе с [lon] — куда поставить карту
 * @property aliases другие названия, по которым её ищут; сервер прежней версии их не присылает
 */
@Serializable
data class Country(
    val code: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val aliases: List<String> = emptyList(),
) {
    val point: GeoPoint get() = GeoPoint(lat, lon)
}

@Serializable
data class City(val name: String, val lat: Double, val lon: Double, val placesCount: Int)

@Serializable
data class Place(
    val id: String,
    val name: String,
    val description: String? = null,
    val category: String,
    val lat: Double,
    val lon: Double,
    val address: String? = null,
    val city: String? = null,
    val openingHours: String? = null,
    val website: String? = null,
    val phone: String? = null,
    val wikipediaUrl: String? = null,
    val visitDurationMin: Int,
    val popularity: Double,
    val imageUrl: String? = null,
    val images: List<String> = emptyList(),
    // Снятое с публикации место видят только модераторы.
    val isPublished: Boolean = true,
    val distanceM: Double? = null,
)

/**
 * Место в том виде, в каком его задаёт модератор. Пустое необязательное поле — null:
 * на сервере оно очищается.
 *
 * @property visitDurationMin своё время на посещение; null — типовое для категории
 */
@Serializable
data class PlaceDraft(
    val name: String,
    val category: String,
    val lat: Double,
    val lon: Double,
    val description: String?,
    val address: String?,
    val city: String?,
    val openingHours: String?,
    val website: String?,
    val phone: String?,
    val wikipediaUrl: String?,
    val visitDurationMin: Int?,
    val popularity: Double,
    val imageUrl: String?,
    val isPublished: Boolean,
)

/** Новая категория. [slug] — постоянный код латиницей, по нему категорию знают места и интересы. */
@Serializable
data class CategoryCreate(val slug: String, val name: String, val defaultVisitMin: Int, val group: String)

@Serializable
data class CategoryUpdate(val name: String, val defaultVisitMin: Int, val group: String)

@Serializable
data class PlacePage(val items: List<Place>, val total: Int)

// --- Поездки ---

/** Номер отеля сервер отдаёт в том виде, в каком сохранил: числом или строкой. */
private object HotelIdSerializer : JsonTransformingSerializer<String>(String.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonPrimitive && !element.isString) JsonPrimitive(element.content) else element
}

/**
 * Точка старта: откуда в этом городе начинается и где заканчивается каждый день.
 *
 * @property kind «hotel» или «point»
 */
@Serializable
data class TripStart(
    val kind: String,
    val name: String? = null,
    val lat: Double,
    val lon: Double,
    @Serializable(with = HotelIdSerializer::class)
    val hotelId: String? = null,
) {
    val point: GeoPoint get() = GeoPoint(lat, lon)
}

/**
 * Город поездки — снимок направления на момент выбора.
 *
 * @property days сколько дней отведено городу; сумма по городам может не совпадать с датами поездки
 */
@Serializable
data class TripDestination(
    val destinationId: Long? = null,
    val name: String,
    val region: String? = null,
    val countryCode: String? = null,
    val country: String? = null,
    val lat: Double,
    val lon: Double,
    val radiusKm: Double,
    val days: Int,
    val start: TripStart? = null,
)

/**
 * @property destinations города по порядку посещения; пусто — городов нет, null — приложение их
 *   не знает. В запросе null не передаётся, и сервер оставляет сохранённые города
 * @property travelProfile выбранный способ передвижения; null — не выбран. В запросе null
 *   не передаётся, и сервер оставляет сохранённый
 * @property archived убрана в архив вручную; null — приложение этого не знает. В запросе null
 *   не передаётся, поэтому возврат из архива — это явное false
 */
@Serializable
data class Trip(
    val id: String,
    val title: String,
    val description: String? = null,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val coverUrl: String? = null,
    val updatedAt: String,
    val deletedAt: String? = null,
    val destinations: List<TripDestination>? = null,
    val travelProfile: TravelProfile? = null,
    val archived: Boolean? = null,
) {
    /** Способ, которым считается маршрут: пока он не выбран — пешком. */
    val routeProfile: TravelProfile get() = travelProfile ?: TravelProfile.Foot

    /** Последний день уже прошёл. Сам последний день ещё действующий. */
    fun isOver(today: LocalDate): Boolean = endDate < today

    /** В архиве поездка, которую убрали туда вручную либо которая закончилась. */
    fun isArchived(today: LocalDate): Boolean = archived == true || isOver(today)
}

@Serializable
data class TripItem(
    val id: String,
    val tripId: String,
    val placeId: String? = null,
    val customTitle: String? = null,
    val customLat: Double? = null,
    val customLon: Double? = null,
    val dayIndex: Int,
    val position: Int,
    // Время по месту, без часового пояса: «10:30» значит 10:30 там, где проходит поездка.
    val startTime: LocalTime? = null,
    val durationMin: Int? = null,
    val updatedAt: String,
    val deletedAt: String? = null,
)

@Serializable
data class TripNote(
    val id: String,
    val tripId: String,
    val itemId: String? = null,
    val text: String = "",
    val photos: List<String> = emptyList(),
    val createdAt: String,
    val updatedAt: String,
    val deletedAt: String? = null,
)

@Serializable
data class SyncRequest(
    val cursor: Long,
    val trips: List<Trip>,
    val items: List<TripItem>,
    val notes: List<TripNote>,
)

@Serializable
data class SyncRejection(val entity: String, val id: String, val reason: String)

/**
 * @property knowsTravelProfile false — сервер старый и способа передвижения не присылает: null
 *   в поездке тогда ничего не значит. Определяется по ответу
 */
@Serializable
data class SyncResponse(
    val cursor: Long,
    val trips: List<Trip>,
    val items: List<TripItem>,
    val notes: List<TripNote>,
    val places: List<Place>,
    val rejected: List<SyncRejection>,
    @Transient val knowsTravelProfile: Boolean = false,
)

/** Поездка в списке: вместе с числом пунктов. */
data class TripSummary(val trip: Trip, val itemsCount: Int)

/** Действующие поездки: все, кроме архивных. */
fun List<TripSummary>.active(today: LocalDate): List<TripSummary> = filterNot { it.trip.isArchived(today) }

/** Поездки из архива. */
fun List<TripSummary>.archived(today: LocalDate): List<TripSummary> = filter { it.trip.isArchived(today) }

/** Пункт расписания вместе с карточкой места, если оно из каталога и уже сохранено на устройстве. */
data class PlannedItem(val item: TripItem, val place: Place?) {
    val title: String? get() = place?.name ?: item.customTitle
    val lat: Double? get() = place?.lat ?: item.customLat
    val lon: Double? get() = place?.lon ?: item.customLon
}

@Serializable
data class DeviceRegistration(
    val token: String,
    val platform: String,
    val timezone: String,
    /** За сколько минут до начала пункта напоминать на этом устройстве. */
    val reminderLeadMin: Int,
)

/** Ответ сервера на загрузку изображения: ссылка относительно адреса сервера. */
@Serializable
data class UploadResponse(val url: String)

// --- Маршруты и рекомендации ---

@Serializable
data class GeoPoint(val lat: Double, val lon: Double)

/**
 * Адрес точки на карте.
 *
 * @property address улица и дом; null — рядом их нет
 * @property attribution подпись источника: по его условиям она стоит рядом с адресом
 */
@Serializable
data class PointAddress(val address: String? = null, val attribution: String? = null)

@Serializable
data class RouteRequest(val profile: TravelProfile, val points: List<GeoPoint>)

@Serializable
data class RouteLeg(val distanceM: Double, val durationS: Double)

@Serializable
data class LineGeometry(val type: String = "LineString", val coordinates: List<List<Double>>)

@Serializable
data class Route(
    val profile: TravelProfile,
    val distanceM: Double,
    val durationS: Double,
    val geometry: LineGeometry,
    val legs: List<RouteLeg>,
    val approximate: Boolean,
    /** Подпись источника, которую нужно показать рядом с маршрутом. */
    val attribution: String? = null,
)

@Serializable
data class PlanRequest(
    val start: GeoPoint,
    val days: Int,
    val interests: List<String>? = null,
    val profile: TravelProfile,
    val pace: Pace,
    val dayStart: LocalTime,
)

@Serializable
data class PlanStop(
    val place: Place,
    val startTime: LocalTime,
    val durationMin: Int,
    val travelDistanceM: Double,
    val travelDurationS: Double,
)

@Serializable
data class PlanDay(val dayIndex: Int, val stops: List<PlanStop>, val distanceM: Double, val durationMin: Int)

@Serializable
data class Plan(val profile: TravelProfile, val days: List<PlanDay>)

// --- Места города и план поездки по городам ---

/** Что загрузить: направление справочника либо своя точка с названием. */
@Serializable
data class AreaRequest(
    val destinationId: Int? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val name: String? = null,
)

/** Состояние загрузки мест города: [Pending] — в очереди или ждёт повтора, [Failed] — попытки кончились. */
@Serializable
enum class AreaStatus {
    @SerialName("pending")
    Pending,

    @SerialName("loading")
    Loading,

    @SerialName("ready")
    Ready,

    @SerialName("failed")
    Failed,
}

/**
 * Город, места и отели которого сервер собирает из открытых источников.
 *
 * @property stage чем занята загрузка: places, details или saving
 * @property retryAfterS через сколько секунд сервер сам повторит неудавшуюся попытку
 * @property error причина последней неудачи: source_unavailable, rate_limited или timeout
 */
@Serializable
data class Area(
    val id: String,
    val radiusKm: Double,
    val status: AreaStatus,
    val stage: String? = null,
    val placesCount: Int,
    val hotelsCount: Int,
    val retryAfterS: Int? = null,
    val error: String? = null,
)

/** @property kind вид размещения: hotel, hostel, guest_house, apartment или motel */
@Serializable
data class Hotel(
    val id: String,
    val name: String,
    val kind: String,
    val lat: Double,
    val lon: Double,
    val address: String? = null,
    val stars: Int? = null,
)

@Serializable
data class HotelPage(val items: List<Hotel>, val total: Int)

/** @property start откуда начинается каждый день; null — с первого места, дороги до него нет */
@Serializable
data class TripPlanDestination(
    val areaId: String?,
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusKm: Double,
    val days: Int,
    val start: GeoPoint?,
)

/** @property includePlaceIds важные места, которые пользователь сам попросил добавить в план */
@Serializable
data class TripPlanRequest(
    val destinations: List<TripPlanDestination>,
    val interests: List<String>,
    val profile: TravelProfile,
    val pace: Pace,
    val includePlaceIds: List<String> = emptyList(),
)

/**
 * @property dayIndex номер дня во всей поездке
 * @property destinationIndex номер города в запросе
 * @property returnLeg дорога от последнего места к точке старта; null — день пуст
 * @property approximate расстояния и время в пути оценены по прямой, а не построены по дорогам
 */
@Serializable
data class TripPlanDay(
    val dayIndex: Int,
    val destinationIndex: Int,
    val stops: List<PlanStop>,
    val distanceM: Double,
    val durationMin: Int,
    val returnLeg: RouteLeg? = null,
    val approximate: Boolean,
)

/** Интересы, для которых в городе не нашлось мест. */
@Serializable
data class UncoveredInterests(val destinationIndex: Int, val interests: List<String>)

/** Выдающееся место города, которого нет в плане: с выбранными интересами оно не совпало. */
@Serializable
data class Highlight(val destinationIndex: Int, val place: Place)

/** @property unplacedPlaceIds места, которые просили добавить, но в план они не поместились */
@Serializable
data class TripPlan(
    val days: List<TripPlanDay>,
    val uncoveredInterests: List<UncoveredInterests>,
    val highlights: List<Highlight> = emptyList(),
    val unplacedPlaceIds: List<String> = emptyList(),
)

/** Способ передвижения — совпадает с профилями маршрутизатора на сервере. */
@Serializable
enum class TravelProfile {
    @SerialName("foot")
    Foot,

    @SerialName("car")
    Car,
}

/** Темп поездки: сколько активного времени сервер закладывает в день. */
@Serializable
enum class Pace {
    @SerialName("relaxed")
    Relaxed,

    @SerialName("normal")
    Normal,

    @SerialName("intense")
    Intense,
}
