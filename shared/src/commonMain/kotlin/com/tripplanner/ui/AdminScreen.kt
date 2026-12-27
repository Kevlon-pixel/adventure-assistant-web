package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.AdminRepository
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.ServerEnvironment
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.data.buildEnvironments
import com.tripplanner.model.User
import com.tripplanner.model.UserRole
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_close
import com.tripplanner.res.admin_access
import com.tripplanner.res.admin_current_server
import com.tripplanner.res.admin_environment
import com.tripplanner.res.admin_switch_confirm
import com.tripplanner.res.admin_switch_text
import com.tripplanner.res.admin_switch_title
import com.tripplanner.res.admin_users
import com.tripplanner.res.admin_users_hint
import com.tripplanner.res.moderator_panel_categories
import com.tripplanner.res.moderator_panel_categories_hint
import com.tripplanner.res.moderator_panel_places
import com.tripplanner.res.moderator_panel_places_hint
import com.tripplanner.res.profile_admin_panel
import com.tripplanner.res.profile_moderator_panel
import com.tripplanner.res.profile_sync_now
import com.tripplanner.res.role_admin_hint
import com.tripplanner.res.role_moderator_hint
import com.tripplanner.res.role_user_hint
import com.tripplanner.res.service_hint
import com.tripplanner.res.service_server
import com.tripplanner.res.service_title
import com.tripplanner.res.tab_catalog
import com.tripplanner.res.users_failed
import com.tripplanner.res.users_nothing
import com.tripplanner.res.users_nothing_hint
import com.tripplanner.res.users_search_hint
import com.tripplanner.res.users_slow
import com.tripplanner.ui.base.Page
import com.tripplanner.ui.base.PagedList
import com.tripplanner.ui.base.PagedLoader
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.launchCatching
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.FieldError
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteDivider
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteOption
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteSearch
import com.tripplanner.ui.kit.RouteSnackbarHost
import com.tripplanner.ui.kit.RouteSpinner
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.ScreenPadding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// --- Панель модератора ---

/**
 * Служебные сведения для тех, кто проверяет приложение: с каким сервером оно работает
 * и как прошла синхронизация. Обычному пользователю это не нужно — синхронизация идёт сама,
 * а адрес сервера задаётся при сборке.
 */
data class ServiceState(val serverUrl: String, val syncing: Boolean = false, val syncError: UiText? = null)

class ServiceViewModel(private val sync: SyncManager, session: SessionStore) :
    StateViewModel<ServiceState>(ServiceState(session.serverUrl)) {

    init {
        viewModelScope.launch {
            sync.state.collect { s -> update { it.copy(syncing = s.running, syncError = s.error?.toUiText()) } }
        }
    }

    fun syncNow() {
        viewModelScope.launch { sync.syncNow() }
    }
}

/** Разделы, доступные модератору и администратору: каталог мест, категории и служебное. */
@Composable
fun ModeratorPanelScreen(
    onBack: () -> Unit,
    onPlaces: () -> Unit,
    onCategories: () -> Unit,
    model: ServiceViewModel = viewModel { with(AppGraph.instance) { ServiceViewModel(sync, session) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            RouteHeader(stringResource(Res.string.profile_moderator_panel), onBack = onBack)
        },
    ) { padding ->
        PanelColumn(padding) {
            RowGroup(stringResource(Res.string.tab_catalog)) {
                RouteRow(
                    title = stringResource(Res.string.moderator_panel_places),
                    onClick = onPlaces,
                    subtitle = stringResource(Res.string.moderator_panel_places_hint),
                    icon = RouteIcons.Pin,
                    tile = true,
                    arrow = true,
                )
                RouteRow(
                    title = stringResource(Res.string.moderator_panel_categories),
                    onClick = onCategories,
                    subtitle = stringResource(Res.string.moderator_panel_categories_hint),
                    icon = RouteIcons.All,
                    tile = true,
                    arrow = true,
                )
            }
            RowGroup(stringResource(Res.string.service_title), stringResource(Res.string.service_hint)) {
                RouteRow(
                    title = stringResource(Res.string.service_server),
                    subtitle = state.serverUrl,
                    icon = RouteIcons.Info,
                    tile = true,
                )
                RouteRow(
                    title = stringResource(Res.string.profile_sync_now),
                    onClick = model::syncNow,
                    icon = RouteIcons.Refresh,
                    tile = true,
                    enabled = !state.syncing,
                    trailing = { if (state.syncing) RouteSpinner() },
                )
                state.syncError?.let {
                    FieldError(it.resolve(), Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp))
                }
            }
        }
    }
}

/** Содержимое панели: группы одна под другой, с теми же отступами, что в профиле. */
@Composable
private fun PanelColumn(padding: PaddingValues, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        content = content,
    )
}

// --- Панель администратора ---

/**
 * @property environments серверы, зашитые в сборку; пусто — при сборке список не задали
 * @property switching true, пока приложение выходит из аккаунта перед переходом на другой сервер
 * @property unsentFor куда не перешли из-за неотправленных правок: нужно согласие их потерять
 */
data class AdminState(
    val serverUrl: String,
    val environments: List<ServerEnvironment>,
    val switching: Boolean = false,
    val unsentFor: ServerEnvironment? = null,
)

class AdminViewModel(
    private val auth: AuthRepository,
    session: SessionStore,
    // Переход на другой сервер должен завершиться, даже когда экран уже закрылся.
    private val appScope: CoroutineScope,
    environments: List<ServerEnvironment> = buildEnvironments,
) : StateViewModel<AdminState>(AdminState(session.serverUrl, environments)) {

    /**
     * Переводит приложение на другой сервер. После этого экран входа открывается сам:
     * сессия очищена, а вход нужен уже на новом сервере.
     *
     * @param discardUnsent пользователь согласился потерять неотправленные правки
     */
    fun switchTo(environment: ServerEnvironment, discardUnsent: Boolean = false) {
        if (current.switching) return
        update { it.copy(switching = true, unsentFor = null) }
        appScope.launchCatching(onError = { update { it.copy(switching = false) } }) {
            val done = auth.switchServer(environment.url, discardUnsent)
            if (!done) update { it.copy(switching = false, unsentFor = environment) }
        }
    }

    fun stay() = update { it.copy(unsentFor = null) }
}

@Composable
fun AdminPanelScreen(
    onBack: () -> Unit,
    onUsers: () -> Unit,
    model: AdminViewModel = viewModel { with(AppGraph.instance) { AdminViewModel(auth, session, scope) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf<ServerEnvironment?>(null) }

    Scaffold(
        topBar = {
            RouteHeader(stringResource(Res.string.profile_admin_panel), onBack = onBack)
        },
    ) { padding ->
        PanelColumn(padding) {
            RowGroup(stringResource(Res.string.admin_access)) {
                RouteRow(
                    title = stringResource(Res.string.admin_users),
                    onClick = onUsers,
                    subtitle = stringResource(Res.string.admin_users_hint),
                    icon = RouteIcons.User,
                    tile = true,
                    arrow = true,
                )
            }
            RowGroup(
                stringResource(Res.string.admin_environment),
                stringResource(Res.string.admin_current_server, state.serverUrl),
            ) {
                if (state.environments.isEmpty()) {
                    // Список при сборке не задали — выбирать не из чего, виден только текущий сервер.
                    RouteRow(
                        title = stringResource(Res.string.service_server),
                        subtitle = state.serverUrl,
                        icon = RouteIcons.Info,
                        tile = true,
                    )
                } else {
                    Column(
                        modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for (environment in state.environments) {
                            val active = environment.url == state.serverUrl
                            RouteOption(
                                title = environment.name,
                                selected = active,
                                onClick = { if (!active) confirming = environment },
                                hint = environment.url,
                                enabled = !state.switching,
                            )
                        }
                    }
                }
            }
        }
    }

    state.unsentFor?.let { environment ->
        UnsentEditsDialog(
            onStay = model::stay,
            onDiscard = { model.switchTo(environment, discardUnsent = true) },
        )
    }

    confirming?.let { environment ->
        RouteDialog(
            title = stringResource(Res.string.admin_switch_title, environment.name),
            text = stringResource(Res.string.admin_switch_text),
            onDismiss = { confirming = null },
            confirm = DialogAction(stringResource(Res.string.admin_switch_confirm)) {
                confirming = null
                model.switchTo(environment)
            },
            dismiss = DialogAction(stringResource(Res.string.action_cancel)) { confirming = null },
        )
    }
}

// --- Пользователи и роли ---

data class UsersState(
    val query: String = "",
    val users: PagedList<User> = PagedList(),
    val ownId: String? = null,
    val message: UiText? = null,
)

class UsersViewModel(private val admin: AdminRepository, session: SessionStore) :
    StateViewModel<UsersState>(UsersState(ownId = session.user.value?.id)) {

    private val loader = PagedLoader(
        scope = viewModelScope,
        pageSize = PAGE_SIZE,
        fetch = { offset, limit ->
            val page = admin.users(current.query, limit, offset)
            // Сервер не сообщает общее число: полная страница значит, что дальше может быть ещё.
            Page(page, hasMore = page.size == limit)
        },
        key = { it.id },
        read = { current.users },
        publish = { list -> update { it.copy(users = list) } },
        onPageError = ::showError,
    )

    init {
        loader.reload()
    }

    fun onQueryChange(value: String) {
        update { it.copy(query = value) }
        loader.reload(debounce = true)
    }

    fun retry() = loader.reload()

    fun loadMore() = loader.loadMore()

    fun setRole(user: User, role: UserRole) {
        if (user.knownRole == role) return
        launch(::showError) {
            val updated = admin.setRole(user.id, role)
            update { state ->
                state.copy(users = state.users.copy(items = state.users.items.map { if (it.id == updated.id) updated else it }))
            }
        }
    }

    fun messageShown() = update { it.copy(message = null) }

    private fun showError(error: Throwable) = update { it.copy(message = error.toUiText()) }

    private companion object {
        const val PAGE_SIZE = 50
    }
}

@Composable
fun UsersScreen(
    onBack: () -> Unit,
    model: UsersViewModel = viewModel { with(AppGraph.instance) { UsersViewModel(admin, session) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val users = state.users

    Scaffold(
        topBar = { RouteHeader(stringResource(Res.string.admin_users), onBack = onBack) },
        snackbarHost = { RouteSnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            RouteSearch(
                value = state.query,
                onValueChange = model::onQueryChange,
                placeholder = stringResource(Res.string.users_search_hint),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(users.items, key = { _, user -> user.id }) { index, user ->
                    // Подгрузка следующей страницы, когда список докручен почти до конца.
                    if (index >= users.items.size - 5) {
                        LaunchedEffect(users.items.size) { model.loadMore() }
                    }
                    // Роль, о которой эта сборка не знает, показывается как её называет сервер.
                    val role = user.knownRole?.let { stringResource(it.title) } ?: user.role
                    // С крупным шрифтом роль сбоку не оставляет места имени и почте — она встаёт под ними.
                    val roleBelow = LocalDensity.current.fontScale > LARGE_FONT_SCALE
                    RouteRow(
                        title = user.displayName,
                        onClick = { editingId = user.id },
                        subtitle = if (roleBelow) "${user.email}\n$role" else user.email,
                        trailing = if (roleBelow) null else ({ Text(role, style = RouteText.t5) }),
                    )
                }
                if (users.items.isEmpty()) {
                    item(key = "empty") {
                        SkeletonOrProblem(
                            problem = if (users.loading || users.error != null) {
                                loadProblem(users.error, Res.string.users_slow, Res.string.users_failed, model::retry)
                            } else {
                                Problem(
                                    stringResource(Res.string.users_nothing),
                                    stringResource(Res.string.users_nothing_hint),
                                )
                            },
                            resetKey = users.attempt,
                        ) {
                            Column {
                                repeat(6) {
                                    PlaceRowSkeleton()
                                    RouteDivider(Modifier.padding(horizontal = ScreenPadding))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    users.items.find { it.id == editingId }?.let { user ->
        RoleDialog(
            user = user,
            isSelf = user.id == state.ownId,
            onDismiss = { editingId = null },
            onPick = { role ->
                editingId = null
                model.setRole(user, role)
            },
        )
    }
}

@Composable
private fun RoleDialog(user: User, isSelf: Boolean, onDismiss: () -> Unit, onPick: (UserRole) -> Unit) {
    RouteDialog(
        title = user.displayName,
        onDismiss = onDismiss,
        confirm = null,
        dismiss = DialogAction(stringResource(Res.string.action_close), onClick = onDismiss),
    ) {
        Hint(user.email)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (role in UserRole.entries) {
                RouteOption(
                    title = stringResource(role.title),
                    selected = user.knownRole == role,
                    onClick = { onPick(role) },
                    hint = stringResource(role.hint),
                    // Себя администратор разжаловать не может — сервер откажет, поэтому и не предлагаем.
                    enabled = !isSelf || role == UserRole.Admin,
                )
            }
        }
    }
}

private val UserRole.hint: StringResource
    get() = when (this) {
        UserRole.User -> Res.string.role_user_hint
        UserRole.Moderator -> Res.string.role_moderator_hint
        UserRole.Admin -> Res.string.role_admin_hint
    }
