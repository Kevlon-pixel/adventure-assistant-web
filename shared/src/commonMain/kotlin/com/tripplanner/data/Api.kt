package com.tripplanner.data

import com.tripplanner.model.AppJson
import com.tripplanner.model.AuthResponse
import com.tripplanner.model.Category
import com.tripplanner.model.CategoryCreate
import com.tripplanner.model.CategoryUpdate
import com.tripplanner.model.City
import com.tripplanner.model.DeviceRegistration
import com.tripplanner.model.EditJson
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
import kotlinx.serialization.json.jsonObject

/** Сервер ответил ошибкой: [status] — код HTTP, сообщение — текст от сервера. */
class ApiException(val status: Int, val detail: String?) : Exception(detail ?: "HTTP $status")

/** До сервера не удалось достучаться: нет сети, неверный адрес, таймаут. */
class NetworkException(cause: Throwable) : Exception("no connection", cause)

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
    ): PlacePage = call(HttpMethod.Get, "/places", auth = false) {
        if (!query.isNullOrBlank()) parameter("q", query.trim())
        if (categories.isNotEmpty()) parameter("categories", categories.joinToString(","))
        if (city != null) parameter("city", city)
        // Только места на участке карты; порядок по умолчанию — от самых известных.
        if (area != null) parameter("bbox", area.toBbox())
        parameter("limit", limit)
        parameter("offset", offset)
    }

    suspend fun place(id: String): Place = call(HttpMethod.Get, "/places/$id", auth = false)

    // --- Управление каталогом (модератор и администратор) ---

    /** Выдача для модератора: вместе с местами, снятыми с публикации. */
    suspend fun managedPlaces(query: String?, categories: Collection<String>, limit: Int, offset: Int): PlacePage =
        call(HttpMethod.Get, "/places") {
            if (!query.isNullOrBlank()) parameter("q", query.trim())
            if (categories.isNotEmpty()) parameter("categories", categories.joinToString(","))
            parameter("include_unpublished", true)
            // По названию: у модератора список — рабочий перечень, а не витрина.
            parameter("sort", "name")
            parameter("limit", limit)
            parameter("offset", offset)
        }

    /** Карточка для правки: с токеном сервер отдаёт модератору и неопубликованное место. */
    suspend fun managedPlace(id: String): Place = call(HttpMethod.Get, "/places/$id")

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

    suspend fun sync(request: SyncRequest): SyncResponse = call(HttpMethod.Post, "/sync") { json(request) }

    suspend fun route(request: RouteRequest): Route = call(HttpMethod.Post, "/routes") { json(request) }

    suspend fun plan(request: PlanRequest): Plan =
        call(HttpMethod.Post, "/recommendations/plan") { json(request) }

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
    private suspend inline fun <reified T> call(
        method: HttpMethod,
        path: String,
        auth: Boolean = true,
        crossinline configure: HttpRequestBuilder.() -> Unit = {},
    ): T {
        var response = execute(method, path, auth) { configure(this) }
        if (auth && response.status == HttpStatusCode.Unauthorized && refreshTokens()) {
            response = execute(method, path, auth = true) { configure(this) }
        }
        if (auth && response.status == HttpStatusCode.Unauthorized) {
            // Обновить сессию не удалось — возвращаем пользователя на экран входа.
            session.clear()
            // Без текста от сервера: экран сам скажет, что нужно войти заново.
            throw ApiException(HttpStatusCode.Unauthorized.value, detail = null)
        }
        if (!response.status.isSuccess()) {
            throw ApiException(response.status.value, errorDetail(response))
        }
        return response.body()
    }

    private suspend fun execute(
        method: HttpMethod,
        path: String,
        auth: Boolean,
        configure: HttpRequestBuilder.() -> Unit,
    ): HttpResponse = try {
        http.request(session.serverUrl + API_PREFIX + path) {
            this.method = method
            if (auth) session.accessToken?.let { bearerAuth(it) }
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
     * Нужен и загрузчику картинок: изображения с сервера отдаются только по токену.
     */
    suspend fun refreshTokens(): Boolean {
        val staleToken = session.accessToken
        return refreshMutex.withLock {
            if (session.accessToken != null && session.accessToken != staleToken) return@withLock true
            val refresh = session.refreshToken ?: return@withLock false
            val response = execute(HttpMethod.Post, "/auth/refresh", auth = false) {
                json(RefreshRequest(refresh))
            }
            if (!response.status.isSuccess()) return@withLock false
            session.saveTokens(response.body<TokenPair>())
            true
        }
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
 * HTTP-клиент для загрузки картинок. Изображения, загруженные на сервер приложения,
 * отдаются только вошедшему пользователю, поэтому запросам к нему добавляется токен
 * доступа, а на отказ 401 токен один раз обновляется. Чужим серверам (Викисклад)
 * токен не уходит.
 */
fun createImageHttpClient(session: SessionStore, api: Api, engine: HttpClientEngine? = null): HttpClient {
    val client = createHttpClient(engine)
    client.plugin(HttpSend).intercept { request ->
        if (!request.url.buildString().startsWith(session.serverUrl + "/")) {
            return@intercept execute(request)
        }
        session.accessToken?.let { request.bearerAuth(it) }
        val call = execute(request)
        if (call.response.status != HttpStatusCode.Unauthorized || !api.refreshTokens()) {
            return@intercept call
        }
        request.headers.remove(HttpHeaders.Authorization)
        session.accessToken?.let { request.bearerAuth(it) }
        execute(request)
    }
    return client
}
