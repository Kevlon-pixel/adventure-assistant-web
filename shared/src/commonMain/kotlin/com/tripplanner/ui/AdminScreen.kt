package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.AdminRepository
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.ServerEnvironment
import com.tripplanner.data.SessionStore
import com.tripplanner.data.buildEnvironments
import com.tripplanner.model.User
import com.tripplanner.model.UserRole
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_clear
import com.tripplanner.res.action_close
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
import com.tripplanner.res.role_admin_hint
import com.tripplanner.res.role_moderator_hint
import com.tripplanner.res.role_user_hint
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
import com.tripplanner.ui.base.toUiText
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// --- Панель модератора ---

/** Разделы, доступные модератору и администратору: каталог мест и категории. */
@Composable
fun ModeratorPanelScreen(onBack: () -> Unit, onPlaces: () -> Unit, onCategories: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.profile_moderator_panel)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PanelItem(Res.string.moderator_panel_places, Res.string.moderator_panel_places_hint, onPlaces)
            PanelItem(Res.string.moderator_panel_categories, Res.string.moderator_panel_categories_hint, onCategories)
        }
    }
}

@Composable
private fun PanelItem(title: StringResource, description: StringResource, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(description)) },
        modifier = Modifier.clickable(onClick = onClick),
    )
    HorizontalDivider()
}

// --- Панель администратора ---

/**
 * @property environments серверы, зашитые в сборку; пусто — при сборке список не задали
 * @property switching true, пока приложение выходит из аккаунта перед переходом на другой сервер
 */
data class AdminState(
    val serverUrl: String,
    val environments: List<ServerEnvironment>,
    val switching: Boolean = false,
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
     */
    fun switchTo(environment: ServerEnvironment) {
        if (current.switching) return
        update { it.copy(switching = true) }
        appScope.launchCatching(onError = { update { it.copy(switching = false) } }) {
            auth.switchServer(environment.url)
        }
    }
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
            TopAppBar(
                title = { Text(stringResource(Res.string.profile_admin_panel)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            PanelItem(Res.string.admin_users, Res.string.admin_users_hint, onUsers)

            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(Res.string.admin_environment), style = MaterialTheme.typography.titleMedium)
                Hint(stringResource(Res.string.admin_current_server, state.serverUrl))
            }
            for (environment in state.environments) {
                val active = environment.url == state.serverUrl
                ListItem(
                    headlineContent = { Text(environment.name) },
                    supportingContent = { Text(environment.url) },
                    leadingContent = { RadioButton(selected = active, onClick = null) },
                    modifier = Modifier.clickable(enabled = !active && !state.switching) { confirming = environment },
                )
            }
        }
    }

    confirming?.let { environment ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(stringResource(Res.string.admin_switch_title, environment.name)) },
            text = { Text(stringResource(Res.string.admin_switch_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = null
                    model.switchTo(environment)
                }) { Text(stringResource(Res.string.admin_switch_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = null }) { Text(stringResource(Res.string.action_cancel)) }
            },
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
    var editing by remember { mutableStateOf<User?>(null) }
    val users = state.users

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(Res.string.admin_users)) }, navigationIcon = { BackButton(onBack) })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = model::onQueryChange,
                placeholder = { Text(stringResource(Res.string.users_search_hint)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (state.query.isNotEmpty()) {
                    {
                        IconButton(onClick = { model.onQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = stringResource(Res.string.action_clear))
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(users.items, key = { _, user -> user.id }) { index, user ->
                    // Подгрузка следующей страницы, когда список докручен почти до конца.
                    if (index >= users.items.size - 5) {
                        LaunchedEffect(users.items.size) { model.loadMore() }
                    }
                    ListItem(
                        headlineContent = { Text(user.displayName) },
                        supportingContent = { Text(user.email) },
                        // Роль, о которой эта сборка не знает, показывается как её называет сервер.
                        trailingContent = { Text(user.knownRole?.let { stringResource(it.title) } ?: user.role) },
                        modifier = Modifier.clickable { editing = user },
                    )
                    HorizontalDivider()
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
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { user ->
        RoleDialog(
            user = user,
            isSelf = user.id == state.ownId,
            onDismiss = { editing = null },
            onPick = { role ->
                editing = null
                model.setRole(user, role)
            },
        )
    }
}

@Composable
private fun RoleDialog(user: User, isSelf: Boolean, onDismiss: () -> Unit, onPick: (UserRole) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(user.displayName) },
        text = {
            Column {
                Text(user.email, color = MaterialTheme.colorScheme.onSurfaceVariant)
                for (role in UserRole.entries) {
                    // Себя администратор разжаловать не может — сервер откажет, поэтому и не предлагаем.
                    val allowed = !isSelf || role == UserRole.Admin
                    ListItem(
                        headlineContent = { Text(stringResource(role.title)) },
                        supportingContent = { Text(stringResource(role.hint)) },
                        leadingContent = {
                            RadioButton(selected = user.knownRole == role, onClick = null, enabled = allowed)
                        },
                        // Прозрачный фон: у окна свой цвет, отличный от цвета списков.
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable(enabled = allowed) { onPick(role) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) } },
    )
}

private val UserRole.hint: StringResource
    get() = when (this) {
        UserRole.User -> Res.string.role_user_hint
        UserRole.Moderator -> Res.string.role_moderator_hint
        UserRole.Admin -> Res.string.role_admin_hint
    }
