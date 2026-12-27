package com.tripplanner.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.tripplanner.res.trip_archived
import com.tripplanner.res.trip_archived_undo
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.stringResource

// Маршруты навигации. Аргументы экранов — поля классов.

@Serializable
data object HomeRoute

@Serializable
data class TripRoute(val tripId: String)

/** Архив поездок: открывается из профиля. */
@Serializable
data object ArchiveRoute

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
    RouteTheme {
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
    val graph = AppGraph.instance
    // Экран поездки, которую убрали в архив, уже закрыт: сообщение показывает тот, что под ним.
    val notices = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val archivedText = stringResource(Res.string.trip_archived)
    val undoText = stringResource(Res.string.trip_archived_undo)
    fun showArchived(tripId: String) {
        val here = nav.currentBackStackEntry?.id
        scope.launch {
            // С открытием другого экрана предложение отменить устаревает: возвращаться ему незачем.
            val leaving = launch {
                nav.currentBackStackEntryFlow.first { it.id != here }
                notices.currentSnackbarData?.dismiss()
            }
            val result = notices.showSnackbar(archivedText, undoText, duration = SnackbarDuration.Long)
            leaving.cancel()
            if (result == SnackbarResult.ActionPerformed) graph.trips.setArchived(tripId, false)
        }
    }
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
        RouteDialog(
            title = stringResource(Res.string.session_expired_title),
            text = stringResource(Res.string.session_expired_text),
            onDismiss = onExpiredShown,
            confirm = DialogAction(stringResource(Res.string.auth_login)) {
                onExpiredShown()
                nav.navigate(AuthRoute)
            },
            dismiss = DialogAction(stringResource(Res.string.session_expired_later), onClick = onExpiredShown),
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
                notices = notices,
                onOpenTrip = { nav.navigate(TripRoute(it)) },
                onCreateTrip = { nav.navigate(TripWizardRoute) },
                onOpenPlace = { nav.navigate(PlaceRoute(it)) },
                onArchive = { nav.navigate(ArchiveRoute) },
                onModeratorPanel = { nav.navigate(ModeratorRoute) },
                onAdminPanel = { nav.navigate(AdminRoute) },
                onSignIn = { nav.navigate(AuthRoute) },
            )
        }
        composable<ArchiveRoute> {
            ArchiveScreen(notices, onBack = { nav.popBackStack() }, onOpenTrip = { nav.navigate(TripRoute(it)) })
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
                signedIn = signedIn,
                onBack = { nav.popBackStack() },
                onArchived = {
                    nav.popBackStack()
                    showArchived(route.tripId)
                },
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
