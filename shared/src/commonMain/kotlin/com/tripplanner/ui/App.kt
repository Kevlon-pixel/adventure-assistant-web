package com.tripplanner.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.tripplanner.AppGraph
import com.tripplanner.data.createImageHttpClient
import com.tripplanner.res.Res
import com.tripplanner.res.auth_login
import com.tripplanner.res.session_expired_later
import com.tripplanner.res.session_expired_text
import com.tripplanner.res.session_expired_title
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.stringResource

// Маршруты навигации. Аргументы экранов — поля классов.

@Serializable
data object HomeRoute

@Serializable
data class TripRoute(val tripId: String)

/** Мастер новой поездки. */
@Serializable
data object TripWizardRoute

/** Правка названия, описания и дат поездки. */
@Serializable
data class TripEditRoute(val tripId: String)

/** Каталог в режиме выбора: найденное место добавляется в указанный день поездки. */
@Serializable
data class PickPlaceRoute(val tripId: String, val dayIndex: Int)

/** Карточка места. Если заданы поездка и день, с карточки можно сразу добавить место в этот день. */
@Serializable
data class PlaceRoute(val placeId: String, val tripId: String? = null, val dayIndex: Int? = null)

/** Вход и регистрация: открывается из профиля, когда гость решил завести аккаунт. */
@Serializable
data object AuthRoute

/** Разделы модератора: места каталога и категории. */
@Serializable
data object ModeratorRoute

/** Разделы администратора: пользователи и роли, выбор окружения. */
@Serializable
data object AdminRoute

@Serializable
data object UsersRoute

/** Каталог глазами модератора: вместе со скрытыми местами, с правкой и добавлением. */
@Serializable
data object CatalogManageRoute

/** placeId == null — новое место. */
@Serializable
data class PlaceEditRoute(val placeId: String? = null)

@Serializable
data object CategoriesRoute

// Основной цвет — изумрудный, акцент — оранжевый (маршрут на карте, главное действие экрана).
// Фон нейтральный светло-серый, содержимое лежит на белых плашках: так видно, что к чему
// относится, а цвет остаётся за тем, что важно.
private val LightColors = lightColorScheme(
    primary = Color(0xFF0B7A5C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5F2E7),
    onPrimaryContainer = Color(0xFF00382A),
    secondary = Color(0xFF46625A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD7EFE5),
    onSecondaryContainer = Color(0xFF0A2E24),
    tertiary = Color(0xFFD9622B),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDCCB),
    onTertiaryContainer = Color(0xFF5A1F04),
    background = Color(0xFFF3F4F6),
    onBackground = Color(0xFF171C1F),
    surface = Color(0xFFF3F4F6),
    onSurface = Color(0xFF171C1F),
    surfaceVariant = Color(0xFFE1E5E8),
    onSurfaceVariant = Color(0xFF586167),
    outline = Color(0xFF7B848A),
    outlineVariant = Color(0xFFCDD2D6),
    // Плашки, нижняя панель, меню и окна — белые; самый тёмный уровень остаётся серым:
    // на нём держатся дорожка переключателя и циферблат выбора времени.
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE9ECEF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF73D9B9),
    onPrimary = Color(0xFF00382A),
    primaryContainer = Color(0xFF005140),
    onPrimaryContainer = Color(0xFFB9F2DD),
    secondary = Color(0xFFB1CCC2),
    onSecondary = Color(0xFF1C352E),
    secondaryContainer = Color(0xFF244A3F),
    onSecondaryContainer = Color(0xFFCDE9DE),
    tertiary = Color(0xFFFFB695),
    onTertiary = Color(0xFF552003),
    tertiaryContainer = Color(0xFF7A3410),
    onTertiaryContainer = Color(0xFFFFDCCB),
    background = Color(0xFF111416),
    onBackground = Color(0xFFE3E6E9),
    surface = Color(0xFF111416),
    onSurface = Color(0xFFE3E6E9),
    surfaceVariant = Color(0xFF3F464B),
    onSurfaceVariant = Color(0xFFBFC6CB),
    outline = Color(0xFF899197),
    outlineVariant = Color(0xFF3F464B),
    surfaceContainerLowest = Color(0xFF0C0E10),
    surfaceContainerLow = Color(0xFF1A1D20),
    surfaceContainer = Color(0xFF1E2225),
    surfaceContainerHigh = Color(0xFF282C30),
    surfaceContainerHighest = Color(0xFF33373B),
)

private val imageHttpClient by lazy {
    AppGraph.instance.let { graph -> createImageHttpClient(graph.session, graph.api) }
}

@Composable
fun App() {
    val graph = AppGraph.instance
    // Картинки загружаются HTTP-клиентом приложения: к своему серверу он ходит с токеном.
    setSingletonImageLoaderFactory { context ->
        ImageLoader.Builder(context)
            .components { add(KtorNetworkFetcherFactory(httpClient = { imageHttpClient })) }
            .build()
    }
    val imageUrls = remember(graph) { ImageUrls(graph.session, graph.photos) }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors) {
        Surface {
            val user by graph.session.user.collectAsStateWithLifecycle()
            val mapStyle by graph.mapPreferences.style.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalImageUrls provides imageUrls, LocalMapStyle provides mapStyle) {
                // Входить необязательно: гость пользуется приложением так же, его поездки
                // лежат на устройстве. Вошедшему при каждом запуске подтягиваем изменения
                // с других устройств и профиль: роль могли выдать, пока приложение было закрыто.
                LaunchedEffect(user?.id) {
                    if (user != null) {
                        graph.sync.requestSync()
                        runCatching { graph.auth.refreshProfile() }
                    }
                }
                // Пока приложение не было на экране, связь могла появиться: неотправленное уходит само.
                LifecycleStartEffect(graph) {
                    graph.syncPending()
                    onStopOrDispose {}
                }
                val expired by graph.session.expired.collectAsStateWithLifecycle()
                MainNavigation(
                    signedIn = user != null,
                    sessionExpired = expired,
                    onExpiredShown = graph.session::expiredShown,
                )
            }
        }
    }
}

@Composable
private fun MainNavigation(signedIn: Boolean, sessionExpired: Boolean, onExpiredShown: () -> Unit) {
    val nav = rememberNavController()
    // Выход из аккаунта, смена сервера, истёкший вход: экраны, открытые вошедшим (панели,
    // правка каталога), остаться не должны — возвращаемся на главный. Мастер новой поездки доступен
    // и гостю: он остаётся вместе со сделанным выбором.
    var wasSignedIn by remember { mutableStateOf(signedIn) }
    LaunchedEffect(signedIn) {
        val inWizard = nav.currentDestination?.hasRoute<TripWizardRoute>() == true
        if (wasSignedIn && !signedIn && !inWizard) nav.popBackStack(HomeRoute, inclusive = false)
        wasSignedIn = signedIn
    }
    if (sessionExpired) {
        AlertDialog(
            onDismissRequest = onExpiredShown,
            title = { Text(stringResource(Res.string.session_expired_title)) },
            text = { Text(stringResource(Res.string.session_expired_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onExpiredShown()
                        nav.navigate(AuthRoute)
                    },
                ) { Text(stringResource(Res.string.auth_login)) }
            },
            dismissButton = {
                TextButton(onClick = onExpiredShown) { Text(stringResource(Res.string.session_expired_later)) }
            },
        )
    }
    // Экраны сменяются сразу, как вкладки главного экрана: плавная подмена одного экрана
    // другим здесь выглядела бы медленнее, чем само действие.
    NavHost(
        navController = nav,
        startDestination = HomeRoute,
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None },
    ) {
        composable<HomeRoute> {
            HomeScreen(
                onOpenTrip = { nav.navigate(TripRoute(it)) },
                onCreateTrip = { nav.navigate(TripWizardRoute) },
                onOpenPlace = { nav.navigate(PlaceRoute(it)) },
                onModeratorPanel = { nav.navigate(ModeratorRoute) },
                onAdminPanel = { nav.navigate(AdminRoute) },
                onSignIn = { nav.navigate(AuthRoute) },
            )
        }
        composable<AuthRoute> {
            AuthScreen(onBack = { nav.popBackStack() }, onDone = { nav.popBackStack() })
        }
        composable<ModeratorRoute> {
            ModeratorPanelScreen(
                onBack = { nav.popBackStack() },
                onPlaces = { nav.navigate(CatalogManageRoute) },
                onCategories = { nav.navigate(CategoriesRoute) },
            )
        }
        composable<AdminRoute> {
            AdminPanelScreen(onBack = { nav.popBackStack() }, onUsers = { nav.navigate(UsersRoute) })
        }
        composable<UsersRoute> {
            UsersScreen(onBack = { nav.popBackStack() })
        }
        composable<CatalogManageRoute> {
            CatalogManageScreen(
                onBack = { nav.popBackStack() },
                onEditPlace = { nav.navigate(PlaceEditRoute(it)) },
            )
        }
        composable<PlaceEditRoute> { entry ->
            PlaceEditScreen(placeId = entry.toRoute<PlaceEditRoute>().placeId, onBack = { nav.popBackStack() })
        }
        composable<CategoriesRoute> {
            CategoriesScreen(onBack = { nav.popBackStack() })
        }
        composable<TripRoute> { entry ->
            val route = entry.toRoute<TripRoute>()
            TripScreen(
                tripId = route.tripId,
                onBack = { nav.popBackStack() },
                onEdit = { nav.navigate(TripEditRoute(route.tripId)) },
                onAddPlace = { day -> nav.navigate(PickPlaceRoute(route.tripId, day)) },
                onOpenPlace = { nav.navigate(PlaceRoute(it)) },
            )
        }
        composable<TripEditRoute> { entry ->
            TripEditScreen(
                tripId = entry.toRoute<TripEditRoute>().tripId,
                onBack = { nav.popBackStack() },
                onSaved = { nav.popBackStack() },
            )
        }
        composable<PickPlaceRoute> { entry ->
            val route = entry.toRoute<PickPlaceRoute>()
            PlacePickerScreen(
                tripId = route.tripId,
                dayIndex = route.dayIndex,
                onBack = { nav.popBackStack() },
                onOpenPlace = { nav.navigate(PlaceRoute(it, route.tripId, route.dayIndex)) },
            )
        }
        composable<PlaceRoute> { entry ->
            val route = entry.toRoute<PlaceRoute>()
            PlaceScreen(
                placeId = route.placeId,
                tripId = route.tripId,
                dayIndex = route.dayIndex,
                onBack = { nav.popBackStack() },
            )
        }
        composable<TripWizardRoute> {
            TripWizardScreen(
                onOpenPlace = { nav.navigate(PlaceRoute(it)) },
                onClose = { nav.popBackStack() },
                onCreated = { id ->
                    nav.popBackStack()
                    nav.navigate(TripRoute(id))
                },
            )
        }
    }
}
