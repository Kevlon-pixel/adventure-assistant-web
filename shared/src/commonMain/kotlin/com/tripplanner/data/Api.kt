package com.tripplanner.data

import com.tripplanner.model.AppJson
import com.tripplanner.model.Area
import com.tripplanner.model.AreaRequest
import com.tripplanner.model.AuthResponse
import com.tripplanner.model.Category
import com.tripplanner.model.CategoryCreate
import com.tripplanner.model.CategoryUpdate
import com.tripplanner.model.City
import com.tripplanner.model.Country
import com.tripplanner.model.Destination
import com.tripplanner.model.DeviceRegistration
import com.tripplanner.model.EditJson
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.PointAddress
import com.tripplanner.model.HotelPage
import com.tripplanner.model.LoginRequest
import com.tripplanner.model.Place
import com.tripplanner.model.PlaceDraft
import com.tripplanner.model.PlacePage
import com.tripplanner.model.Plan
import com.tripplanner.model.PlanRequest
import com.tripplanner.model.RefreshRequest
import com.tripplanner.model.RegisterRequest
import com.tripplanner.model.RoleUpdate
import com.tripplanner.model.Route
import com.tripplanner.model.RouteRequest
import com.tripplanner.model.SyncRequest
import com.tripplanner.model.SyncResponse
import com.tripplanner.model.TokenPair
import com.tripplanner.model.TripPlan
import com.tripplanner.model.TripPlanRequest
import com.tripplanner.model.UploadResponse
import com.tripplanner.model.User
import com.tripplanner.model.UserUpdate
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.plugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Сервер ответил ошибкой: [status] — код HTTP, сообщение — текст от сервера.
 *
 * @property retryAfterS через сколько секунд сервер просит повторить запрос; null — не сказал
 */
class ApiException(val status: Int, val detail: String?, val retryAfterS: Int? = null) : Exception(detail ?: "HTTP $status")

/** До сервера не удалось достучаться: нет сети, неверный адрес, таймаут. */
class NetworkException(cause: Throwable) : Exception("no connection", cause)

/** Сбой пройдёт сам: нет связи, сервер перегружен или просит подождать. */
internal fun Throwable.isTemporary(): Boolean =
    this is NetworkException || (this is ApiException && (status >= 500 || status == HttpStatusCode.TooManyRequests.value))

/** Клиент API сервера. Сам подставляет токен и обновляет его, когда тот истёк. */
class Api(private val session: SessionStore, private val http: HttpClient = createHttpClient()) {
    private val refreshMutex = Mutex()

    // --- Вход ---

    suspend fun login(email: String, password: String): AuthResponse =
        call(HttpMethod.Post, "/auth/login", auth = false) { json(LoginRequest(email, password)) }

    suspend fun register(email: String, password: String, displayName: String): AuthResponse =
        call(HttpMethod.Post, "/auth/register", auth = false) {
            json(RegisterRequest(email, password, displayName))
        }

    /** Завершает вход на сервере: после этого токен обновления больше ничего не даёт. */
    suspend fun logout(refreshToken: String) {
        call<Unit>(HttpMethod.Post, "/auth/logout", auth = false) { json(RefreshRequest(refreshToken)) }
    }

    suspend fun me(): User = call(HttpMethod.Get, "/users/me")

    suspend fun updateMe(update: UserUpdate): User = call(HttpMethod.Patch, "/users/me") { json(update) }

    // --- Каталог ---

    suspend fun categories(): List<Category> = call(HttpMethod.Get, "/categories", auth = false)

    suspend fun cities(): List<City> = call(HttpMethod.Get, "/cities", auth = false)

    suspend fun places(
        query: String?,
        categories: Collection<String>,
        city: String?,
        limit: Int,
        offset: Int,
        area: MapArea? = null,
        near: Destination? = null,
    ): PlacePage = call(HttpMethod.Get, "/places", auth = false) {
        if (!query.isNullOrBlank()) parameter("q", query.trim())
        if (categories.isNotEmpty()) parameter("categories", categories.joinToString(","))
        if (city != null) parameter("city", city)
        // Только места на участке карты; порядок по умолчанию — от самых известных.
        if (area != null) parameter("bbox", area.toBbox())
        // Только места в круге города.
        if (near != null) {
            parameter("lat", near.lat)
            parameter("lon", near.lon)
            parameter("radius_m", near.radiusKm * 1000)
        }
        parameter("limit", limit)
        parameter("offset", offset)
    }

    suspend fun place(id: String): Place = call(HttpMethod.Get, "/places/$id", auth = false)

    // --- Направления поездок ---

    suspend fun countries(): List<Country> = call(HttpMethod.Get, "/destinations/countries", auth = false)

    /**
     * Населённые пункты, название которых начинается с [query], — от крупных к мелким.
     *
     * @param country код страны; null — по всему миру
     */
    suspend fun searchDestinations(query: String, country: String?, limit: Int): List<Destination> =
        call(HttpMethod.Get, "/destinations/search", auth = false) {
            parameter("q", query)
            if (country != null) parameter("country", country)
            parameter("limit", limit)
        }

    /** Населённый пункт для точки на карте; рядом ничего нет и [name] не задано — ошибка 404. */
    suspend fun resolveDestination(point: GeoPoint, name: String?): Destination =
        call(HttpMethod.Get, "/destinations/resolve", auth = false) {
            parameter("lat", point.lat)
            parameter("lon", point.lon)
            if (name != null) parameter("name", name)
        }

    /** Улица и дом рядом с точкой; источник не знает адреса — [PointAddress.address] пуст. */
    suspend fun address(point: GeoPoint): PointAddress =
        call(HttpMethod.Get, "/destinations/address", guestAllowed = true) {
            parameter("lat", point.lat)
            parameter("lon", point.lon)
        }

    // --- Места и отели городов ---

    /** Просит сервер собрать места города. Повторный запрос безопасен, а после неудачи начинает новую попытку. */
    suspend fun requestArea(request: AreaRequest): Area =
        call(HttpMethod.Post, "/areas", guestAllowed = true) { json(request) }

    suspend fun area(id: String): Area = call(HttpMethod.Get, "/areas/$id", auth = false)

    /** Отели города по алфавиту; [query] — часть названия. */
    suspend fun hotels(areaId: String, query: String, limit: Int, offset: Int): HotelPage =
        call(HttpMethod.Get, "/areas/$areaId/hotels", auth = false) {
            if (query.isNotBlank()) parameter("q", query.trim())
            parameter("limit", limit)
            parameter("offset", offset)
        }

    // --- Управление каталогом (модератор и администратор) ---

    /** Выдача для модератора: вместе с местами, снятыми с публикации. */
    suspend fun managedPlaces(query: String?, categories: Collection<String>, limit: Int, offset: Int): PlacePage =
        call(HttpMethod.Get, "/places", guestAllowed = true) {
            if (!query.isNullOrBlank()) parameter("q", query.trim())
            if (categories.isNotEmpty()) parameter("categories", categories.joinToString(","))
            parameter("include_unpublished", true)
            // По названию: у модератора список — рабочий перечень, а не витрина.
            parameter("sort", "name")
            parameter("limit", limit)
            parameter("offset", offset)
        }

    /** Карточка для правки: с токеном сервер отдаёт модератору и неопубликованное место. */
    suspend fun managedPlace(id: String): Place = call(HttpMethod.Get, "/places/$id", guestAllowed = true)

    suspend fun createPlace(draft: PlaceDraft): Place =
        call(HttpMethod.Post, "/places") { json(EditJson.encodeToJsonElement(PlaceDraft.serializer(), draft)) }

    suspend fun updatePlace(id: String, draft: PlaceDraft): Place =
        call(HttpMethod.Patch, "/places/$id") { json(EditJson.encodeToJsonElement(PlaceDraft.serializer(), draft)) }

    suspend fun deletePlace(id: String) {
        call<Unit>(HttpMethod.Delete, "/places/$id")
    }

    suspend fun createCategory(category: CategoryCreate): Category =
        call(HttpMethod.Post, "/categories") { json(category) }

    suspend fun updateCategory(id: Int, update: CategoryUpdate): Category =
        call(HttpMethod.Patch, "/categories/$id") { json(update) }

    suspend fun deleteCategory(id: Int) {
        call<Unit>(HttpMethod.Delete, "/categories/$id")
    }

    // --- Администрирование ---

    suspend fun users(query: String?, limit: Int, offset: Int): List<User> = call(HttpMethod.Get, "/admin/users") {
        if (!query.isNullOrBlank()) parameter("q", query.trim())
        parameter("limit", limit)
        parameter("offset", offset)
    }

    suspend fun setRole(userId: String, role: String): User =
        call(HttpMethod.Patch, "/admin/users/$userId/role") { json(RoleUpdate(role)) }

    // --- Поездки, маршруты, рекомендации ---

    suspend fun sync(request: SyncRequest): SyncResponse {
        val answer: JsonObject = call(HttpMethod.Post, "/sync") { json(request) }
        val response = AppJson.decodeFromJsonElement(SyncResponse.serializer(), answer)
        // После разбора пропущенное поле не отличить от null, а значат они разное.
        val trips = answer["trips"]?.jsonArray.orEmpty()
        return response.copy(knowsTravelProfile = trips.all { "travel_profile" in it.jsonObject })
    }

    suspend fun route(request: RouteRequest): Route = call(HttpMethod.Post, "/routes", guestAllowed = true) { json(request) }

    suspend fun plan(request: PlanRequest): Plan =
        call(HttpMethod.Post, "/recommendations/plan", guestAllowed = true) { json(request) }

    /** План поездки по городам. Пока места какого-то города не загружены, — ошибка 409. */
    suspend fun tripPlan(request: TripPlanRequest): TripPlan =
        call(HttpMethod.Post, "/recommendations/trip-plan", guestAllowed = true) { json(request) }

    /** Загружает снимок в формате JPEG и возвращает ссылку на него относительно адреса сервера. */
    suspend fun uploadImage(bytes: ByteArray): String = call<UploadResponse>(HttpMethod.Post, "/uploads/images") {
        setBody(
            MultiPartFormDataContent(
                formData {
                    append(
                        "file",
                        bytes,
                        Headers.build {
                            append(HttpHeaders.ContentType, "image/jpeg")
                            append(HttpHeaders.ContentDisposition, "filename=\"photo.jpg\"")
                        },
                    )
                },
            ),
        )
    }.url

    // --- Уведомления ---

    /** Сообщает серверу токен устройства, его часовой пояс и срок: туда и тогда пойдут напоминания. */
    suspend fun registerDevice(token: String, platform: String, timezone: String, reminderLeadMin: Int) {
        call<Unit>(HttpMethod.Put, "/devices") {
            json(DeviceRegistration(token, platform, timezone, reminderLeadMin))
        }
    }

    suspend fun unregisterDevice(token: String) {
        call<Unit>(HttpMethod.Delete, "/devices") { parameter("token", token) }
    }

    // --- Внутреннее ---

    // Параметр настройки запроса намеренно не называется build: у HttpRequestBuilder есть
    // собственный метод build(), и внутри блока запроса вызов build() попадал бы в него,
    // молча отбрасывая тело и параметры.
    // guestAllowed — вход для запроса необязателен: если он закончился, ответ получит гость.
    private suspend inline fun <reified T> call(
        method: HttpMethod,
        path: String,
        auth: Boolean = true,
        guestAllowed: Boolean = false,
        crossinline configure: HttpRequestBuilder.() -> Unit = {},
    ): T {
        val token = if (auth) session.accessToken else null
        var response = execute(method, path, token) { configure(this) }
        if (auth && response.status == HttpStatusCode.Unauthorized) {
            if (refreshTokens(token)) {
                response = execute(method, path, session.accessToken) { configure(this) }
            } else if (guestAllowed && token != null) {
                response = execute(method, path, token = null) { configure(this) }
            }
        }
        if (auth && response.status == HttpStatusCode.Unauthorized && session.refreshToken == null) {
            // Вход закончился. Без текста от сервера: экран сам скажет, что нужно войти заново.
            throw ApiException(HttpStatusCode.Unauthorized.value, detail = null)
        }
        if (!response.status.isSuccess()) {
            throw ApiException(
                response.status.value,
                errorDetail(response),
                response.headers[HttpHeaders.RetryAfter]?.toIntOrNull(),
            )
        }
        return response.body()
    }

    private suspend fun execute(
        method: HttpMethod,
        path: String,
        token: String?,
        configure: HttpRequestBuilder.() -> Unit,
    ): HttpResponse = try {
        http.request(session.serverUrl + API_PREFIX + path) {
            this.method = method
            if (token != null) bearerAuth(token)
            configure(this)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw NetworkException(e)
    }

    /**
     * Обновляет пару токенов. Несколько запросов могут получить 401 одновременно —
     * обновление выполняет первый, остальные дожидаются и используют его результат.
     * Нужен и загрузчику картинок.
     *
     * Вход завершается, только если сервер прямо ответил, что токен обновления не действует.
     * Любой другой сбой бросает временную ошибку, а сессия остаётся.
     *
     * @param staleToken токен, с которым пришёл отказ
     * @return false — вход закончился, дальше приложением пользуется гость
     */
    suspend fun refreshTokens(staleToken: String? = session.accessToken): Boolean = refreshMutex.withLock {
        if (session.accessToken != null && session.accessToken != staleToken) return@withLock true
        val refresh = session.refreshToken
        if (refresh == null) {
            // Профиль без токенов: обновлять нечего, войти придётся заново.
            if (session.user.value != null) session.expire()
            return@withLock false
        }
        val response = execute(HttpMethod.Post, "/auth/refresh", token = null) { json(RefreshRequest(refresh)) }
        val tokens = when {
            response.status.isSuccess() -> try {
                response.body<TokenPair>()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ответил не наш сервер (страница входа в чужую сеть) либо ответ оборвался.
                throw NetworkException(e)
            }
            response.status == HttpStatusCode.Unauthorized -> null
            else -> {
                val error = ApiException(response.status.value, errorDetail(response))
                throw if (error.isTemporary()) error else NetworkException(error)
            }
        }
        // Пока ждали ответа, пользователь мог выйти или войти заново: ответ уже не о нём.
        if (session.refreshToken != refresh) return@withLock session.accessToken != null
        if (tokens == null) session.expire() else session.saveTokens(tokens)
        tokens != null
    }

    /** Текст ошибки из ответа сервера либо null, если сервер его не прислал. */
    private suspend fun errorDetail(response: HttpResponse): String? {
        val text = runCatching { response.bodyAsText() }.getOrNull() ?: return null
        val detail = runCatching { AppJson.parseToJsonElement(text).jsonObject["detail"] }.getOrNull()
        return when (detail) {
            // FastAPI отдаёт либо строку, либо список ошибок валидации с полем msg.
            is JsonPrimitive -> detail.content
            is JsonArray -> ((detail.firstOrNull() as? JsonObject)?.get("msg") as? JsonPrimitive)?.content
            else -> null
        }
    }

    private inline fun <reified B> HttpRequestBuilder.json(body: B) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private companion object {
        const val API_PREFIX = "/api/v1"
    }
}

const val USER_AGENT = "TripPlanner/0.1 (Android/iOS; student project)"

/** HTTP-клиент приложения. [engine] задаётся в тестах, чтобы подменить сервер заглушкой. */
fun createHttpClient(engine: HttpClientEngine? = null): HttpClient {
    val configure: HttpClientConfig<*>.() -> Unit = {
        expectSuccess = false
        install(ContentNegotiation) { json(AppJson) }
        // Викисклад, откуда берутся фотографии мест, отклоняет запросы с безликим
        // User-Agent HTTP-библиотеки, поэтому приложение представляется явно.
        install(UserAgent) { agent = USER_AGENT }
        install(HttpTimeout) {
            connectTimeoutMillis = 8_000
            requestTimeoutMillis = 30_000
        }
    }
    return if (engine != null) HttpClient(engine, configure) else HttpClient(configure)
}

/**
 * HTTP-клиент для загрузки картинок. Фотографии заметок сервер отдаёт только их владельцу,
 * поэтому запросам к нему добавляется токен доступа, а на отказ 401 токен один раз
 * обновляется. Если вход закончился, запрос повторяется без токена: фотографии каталога
 * видны и гостю. Чужим серверам (Викисклад) токен не уходит.
 */
fun createImageHttpClient(session: SessionStore, api: Api, engine: HttpClientEngine? = null): HttpClient {
    val client = createHttpClient(engine)
    client.plugin(HttpSend).intercept { request ->
        if (!request.url.buildString().startsWith(session.serverUrl + "/")) {
            return@intercept execute(request)
        }
        val token = session.accessToken ?: return@intercept execute(request)
        request.bearerAuth(token)
        val call = execute(request)
        if (call.response.status != HttpStatusCode.Unauthorized) return@intercept call
        val renewed = api.refreshTokens(token)
        request.headers.remove(HttpHeaders.Authorization)
        if (renewed) session.accessToken?.let { request.bearerAuth(it) }
        execute(request)
    }
    return client
}
