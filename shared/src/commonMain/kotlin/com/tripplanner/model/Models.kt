package com.tripplanner.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy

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
)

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

@Serializable
data class SyncResponse(
    val cursor: Long,
    val trips: List<Trip>,
    val items: List<TripItem>,
    val notes: List<TripNote>,
    val places: List<Place>,
    val rejected: List<SyncRejection>,
)

/** Поездка в списке: вместе с числом пунктов. */
data class TripSummary(val trip: Trip, val itemsCount: Int)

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
