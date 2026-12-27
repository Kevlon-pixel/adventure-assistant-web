package com.tripplanner

import androidx.lifecycle.viewModelScope
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.MapSettings
import com.tripplanner.data.Api
import com.tripplanner.data.AreaRepository
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.DestinationRepository
import com.tripplanner.data.LocalStore
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.PushRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.TripRepository
import com.tripplanner.data.createHttpClient
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.TokenPair
import com.tripplanner.model.User
import com.tripplanner.ui.base.StateViewModel
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headers
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Общая часть тестов моделей экранов: главный поток под управлением теста и сервер-заглушка. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class ScreenModelTest {
    protected val dispatcher = StandardTestDispatcher()
    private val models = mutableListOf<StateViewModel<*>>()

    @BeforeTest
    fun setMainDispatcher() = Dispatchers.setMain(dispatcher)

    /**
     * Запросы идут в настоящих фоновых потоках и возвращаются на главный. Пока хоть один не
     * закончен, подменять главный поток нельзя, поэтому модели сначала останавливаются.
     */
    @AfterTest
    fun stopModelsAndResetMainDispatcher() {
        runTest(dispatcher) { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    /** Модель, которая будет остановлена после теста. */
    protected fun <M : StateViewModel<*>> M.tracked(): M = also { models += it }

    protected suspend fun <S> StateViewModel<S>.await(condition: (S) -> Boolean): S = state.first(condition)

    protected object NoPhotos : PhotoStore {
        override suspend fun save(bytes: ByteArray): String = error("not used")

        override suspend fun read(ref: String): ByteArray? = null

        override suspend fun delete(ref: String) = Unit

        override suspend fun clear() = Unit

        override fun displayUrl(ref: String): String = ref
    }

    /**
     * Настоящий слой данных. [server] получает «МЕТОД путь?параметры» без общей приставки и тело
     * запроса, возвращает код и JSON либо null — «нет сети».
     */
    protected class Env(
        // Фоновая синхронизация в тестах отключена: область уже отменена.
        syncScope: CoroutineScope = CoroutineScope(Job().apply { cancel() }),
        driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) },
        private val server: suspend (call: String, body: String) -> Pair<HttpStatusCode, String>?,
    ) {
        /** Запросы вместе с телом. */
        val calls = CopyOnWriteArrayList<Pair<String, String>>()

        /** Через сколько секунд сервер просит повторить, когда отвечает 503. */
        @Volatile
        var retryAfterS = 0
        val session = SessionStore(MapSettings()).apply { serverUrl = "http://test" }
        val store = LocalStore(driver)
        private val api = Api(
            session,
            createHttpClient(
                MockEngine { request ->
                    val query = request.url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
                    val call = "${request.method.value} ${request.url.encodedPath.removePrefix("/api/v1")}$query"
                    val body = request.body.toByteArray().decodeToString()
                    calls += call to body
                    val (status, answer) = server(call, body) ?: throw IOException("offline")
                    val busy = status == HttpStatusCode.ServiceUnavailable && retryAfterS > 0
                    respond(
                        answer,
                        status,
                        headers {
                            append(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                            if (busy) append(HttpHeaders.RetryAfter, "$retryAfterS")
                        },
                    )
                },
            ),
        )

        val sync = SyncManager(store, api, session, NoPhotos, syncScope)
        val trips = TripRepository(store, sync)
        val catalog = CatalogRepository(store, api)
        val destinations = DestinationRepository(api)
        val areas = AreaRepository(api)
        val push = PushRepository(api, session, MapSettings())
        val auth = AuthRepository(session, api, store, sync, NoPhotos, push)

        fun signIn(interests: List<String> = emptyList()) {
            session.saveTokens(TokenPair("access", "refresh"))
            session.saveUser(User("user-1", "anna@example.com", "Анна", "user", interests))
        }

        fun bodies(call: String): List<String> = calls.filter { it.first == call }.map { it.second }
    }
}
