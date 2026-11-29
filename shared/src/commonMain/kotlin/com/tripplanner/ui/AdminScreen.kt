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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.ServerEnvironment
import com.tripplanner.data.buildEnvironments
import com.tripplanner.data.userMessage
import com.tripplanner.model.User
import com.tripplanner.model.UserRole
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// --- Панель модератора ---

/** Разделы, доступные модератору и администратору: каталог мест и категории. */
@Composable
fun ModeratorPanelScreen(onBack: () -> Unit, onPlaces: () -> Unit, onCategories: () -> Unit) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("Панель модератора") }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PanelItem("Места каталога", "Правка, добавление, скрытие и удаление мест", onPlaces)
            PanelItem("Категории", "Названия и типовое время на посещение", onCategories)
        }
    }
}

@Composable
private fun PanelItem(title: String, description: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        modifier = Modifier.clickable(onClick = onClick),
    )
    HorizontalDivider()
}

// --- Панель администратора ---

class AdminViewModel : ViewModel() {
    private val graph = AppGraph.instance

    /** Серверы, зашитые в сборку. Пусто — при сборке список не задали. */
    val environments: List<ServerEnvironment> = buildEnvironments
    val serverUrl: String get() = graph.session.serverUrl

    /** true, пока приложение выходит из аккаунта перед переходом на другой сервер. */
    var switching by mutableStateOf(false)
        private set

    /**
     * Переводит приложение на другой сервер. После этого экран входа открывается сам:
     * сессия очищена, а вход нужен уже на новом сервере.
     */
    fun switchTo(environment: ServerEnvironment) {
        if (switching) return
        switching = true
        // Не в области экрана: он закроется, как только сессия очистится.
        graph.scope.launch { graph.auth.switchServer(environment.url) }
    }
}

@Composable
fun AdminPanelScreen(onBack: () -> Unit, onUsers: () -> Unit, model: AdminViewModel = viewModel { AdminViewModel() }) {
    var confirming by remember { mutableStateOf<ServerEnvironment?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Панель администратора") }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            PanelItem("Пользователи и роли", "Кто может править каталог и управлять сервером", onUsers)

            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Окружение", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Сервер, с которым работает приложение: ${model.serverUrl}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (environment in model.environments) {
                val current = environment.url == model.serverUrl
                ListItem(
                    headlineContent = { Text(environment.name) },
                    supportingContent = { Text(environment.url) },
                    leadingContent = { RadioButton(selected = current, onClick = null) },
                    modifier = Modifier.clickable(enabled = !current && !model.switching) { confirming = environment },
                )
            }
        }
    }

    confirming?.let { environment ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text("Перейти на «${environment.name}»?") },
            text = {
                Text(
                    "Вы выйдете из аккаунта: у каждого сервера свои пользователи и поездки. " +
                        "Несинхронизированные правки перед выходом будут отправлены.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = null
                    model.switchTo(environment)
                }) { Text("Перейти") }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Отмена") } },
        )
    }
}

// --- Пользователи и роли ---

class UsersViewModel : ViewModel() {
    private val graph = AppGraph.instance
    private var searchJob: Job? = null

    val ownId: String? = graph.session.user.value?.id

    var query by mutableStateOf("")
        private set
    var users by mutableStateOf<List<User>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set

    /** false — показаны все найденные пользователи, подгружать нечего. */
    private var hasMore = true
    var loadError by mutableStateOf<String?>(null)
        private set

    /** Номер поискового запроса: с каждым новым скелетон и его таймер начинаются заново. */
    var attempt by mutableStateOf(0)
        private set
    var message by mutableStateOf<String?>(null)

    init {
        load(offset = 0, debounce = false)
    }

    fun onQueryChange(value: String) {
        query = value
        load(offset = 0, debounce = true)
    }

    fun retry() = load(offset = 0, debounce = false)

    fun loadMore() {
        if (!loading && hasMore) load(offset = users.size, debounce = false)
    }

    fun setRole(user: User, role: UserRole) {
        if (user.knownRole == role) return
        viewModelScope.launch {
            try {
                val updated = graph.admin.setRole(user.id, role)
                users = users.map { if (it.id == updated.id) updated else it }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = roleErrorText(e)
            }
        }
    }

    private fun load(offset: Int, debounce: Boolean) {
        // Новый запрос отменяет предыдущий: важен только ответ на последний ввод.
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            loading = true
            if (offset == 0) {
                users = emptyList()
                hasMore = true
                loadError = null
                attempt++
            }
            try {
                val page = graph.admin.users(query, limit = PAGE_SIZE, offset = offset)
                users = if (offset == 0) page else users + page
                hasMore = page.size == PAGE_SIZE
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (offset == 0) loadError = e.userMessage() else message = e.userMessage()
            } finally {
                loading = false
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 50
        const val SEARCH_DEBOUNCE_MS = 400L
    }
}

/** Отказы сервера, причину которых стоит объяснить по-русски. */
private fun roleErrorText(error: Throwable): String = when (error.message) {
    "Administrators cannot demote themselves" -> "Снять роль администратора с самого себя нельзя"
    else -> error.userMessage()
}

@Composable
fun UsersScreen(onBack: () -> Unit, model: UsersViewModel = viewModel { UsersViewModel() }) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(model.message, snackbar) { model.message = null }
    var editing by remember { mutableStateOf<User?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Пользователи и роли") }, navigationIcon = { BackButton(onBack) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = model.query,
                onValueChange = model::onQueryChange,
                placeholder = { Text("Почта или имя") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (model.query.isNotEmpty()) {
                    {
                        IconButton(onClick = { model.onQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "Очистить")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(model.users, key = { _, user -> user.id }) { index, user ->
                    // Подгрузка следующей страницы, когда список докручен почти до конца.
                    if (index >= model.users.size - 5) {
                        LaunchedEffect(model.users.size) { model.loadMore() }
                    }
                    ListItem(
                        headlineContent = { Text(user.displayName) },
                        supportingContent = { Text(user.email) },
                        trailingContent = { Text(user.knownRole?.title ?: user.role) },
                        modifier = Modifier.clickable { editing = user },
                    )
                    HorizontalDivider()
                }
                if (model.users.isEmpty()) {
                    item(key = "empty") {
                        SkeletonOrProblem(problem = usersProblem(model), resetKey = model.attempt) {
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
            isSelf = user.id == model.ownId,
            onDismiss = { editing = null },
            onPick = { role ->
                editing = null
                model.setRole(user, role)
            },
        )
    }
}

private fun usersProblem(model: UsersViewModel): Problem {
    val error = model.loadError
    return when {
        model.loading -> slowLoadingProblem("Список пользователей загружается слишком долго", model::retry)
        error != null -> Problem("Не удалось загрузить пользователей", error, "Повторить" to model::retry)
        else -> Problem("Никого не найдено", "Измените запрос")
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
                        headlineContent = { Text(role.title) },
                        supportingContent = { Text(roleDescription(role)) },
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
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

private fun roleDescription(role: UserRole): String = when (role) {
    UserRole.User -> "Свои поездки"
    UserRole.Moderator -> "Ещё и правка каталога"
    UserRole.Admin -> "Ещё и роли, и выбор окружения"
}
