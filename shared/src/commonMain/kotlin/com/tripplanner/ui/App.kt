package com.tripplanner.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.tripplanner.AppGraph
import com.tripplanner.data.createImageHttpClient
import kotlinx.serialization.Serializable

// Маршруты навигации. Аргументы экранов — поля классов.

@Serializable
data object HomeRoute

@Serializable
data class TripRoute(val tripId: String)

/** tripId == null — создание новой поездки. */
@Serializable
data class TripEditRoute(val tripId: String? = null)

/** Каталог в режиме выбора: найденное место добавляется в указанный день поездки. */
@Serializable
data class PickPlaceRoute(val tripId: String, val dayIndex: Int)

/** Карточка места. Если заданы поездка и день, с карточки можно сразу добавить место в этот день. */
@Serializable
data class PlaceRoute(val placeId: String, val tripId: String? = null, val dayIndex: Int? = null)

@Serializable
data object PlanRoute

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

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6F5C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFBCEBDD),
    onPrimaryContainer = Color(0xFF05382C),
    secondary = Color(0xFF4F635C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1E8DF),
    onSecondaryContainer = Color(0xFF0C1F1A),
    tertiary = Color(0xFFD9622B),
    onTertiary = Color.White,
    background = Color(0xFFF6FAF8),
    surface = Color(0xFFF6FAF8),
    surfaceVariant = Color(0xFFDCE5E0),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F5F2),
    surfaceContainer = Color(0xFFEAEFEC),
    surfaceContainerHigh = Color(0xFFE4EAE6),
    surfaceContainerHighest = Color(0xFFDFE4E1),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FD5BF),
    onPrimary = Color(0xFF05382C),
    primaryContainer = Color(0xFF155244),
    onPrimaryContainer = Color(0xFFBCEBDD),
    secondary = Color(0xFFB4CCC3),
    onSecondary = Color(0xFF20352F),
    secondaryContainer = Color(0xFF364B45),
    onSecondaryContainer = Color(0xFFD1E8DF),
    tertiary = Color(0xFFFFB695),
    onTertiary = Color(0xFF552003),
    background = Color(0xFF0F1513),
    surface = Color(0xFF0F1513),
    surfaceVariant = Color(0xFF404945),
    surfaceContainerLowest = Color(0xFF0A0F0D),
    surfaceContainerLow = Color(0xFF171D1B),
    surfaceContainer = Color(0xFF1B211F),
    surfaceContainerHigh = Color(0xFF252B29),
    surfaceContainerHighest = Color(0xFF303634),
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
            if (user == null) {
                AuthScreen()
            } else CompositionLocalProvider(LocalImageUrls provides imageUrls, LocalMapStyle provides mapStyle) {
                // При каждом входе в приложение подтягиваем изменения с других устройств
                // и профиль: роль могли выдать, пока приложение было закрыто.
                LaunchedEffect(user?.id) {
                    graph.sync.requestSync()
                    runCatching { graph.auth.refreshProfile() }
                }
                MainNavigation()
            }
        }
    }
}

@Composable
private fun MainNavigation() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = HomeRoute) {
        composable<HomeRoute> {
            HomeScreen(
                onOpenTrip = { nav.navigate(TripRoute(it)) },
                onCreateTrip = { nav.navigate(TripEditRoute()) },
                onPlan = { nav.navigate(PlanRoute) },
                onOpenPlace = { nav.navigate(PlaceRoute(it)) },
                onModeratorPanel = { nav.navigate(ModeratorRoute) },
                onAdminPanel = { nav.navigate(AdminRoute) },
            )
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
            val route = entry.toRoute<TripEditRoute>()
            TripEditScreen(
                tripId = route.tripId,
                onBack = { nav.popBackStack() },
                onSaved = { id ->
                    nav.popBackStack()
                    // После создания сразу открываем новую поездку; после правки возвращаемся в неё же.
                    if (route.tripId == null) nav.navigate(TripRoute(id))
                },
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
        composable<PlanRoute> {
            PlanScreen(
                onBack = { nav.popBackStack() },
                onCreated = { id ->
                    nav.popBackStack()
                    nav.navigate(TripRoute(id))
                },
            )
        }
    }
}
