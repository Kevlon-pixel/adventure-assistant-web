package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.userMessage
import com.tripplanner.model.Category
import com.tripplanner.model.TripSummary
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private enum class HomeTab(val title: String) {
    Trips("Поездки"),
    Catalog("Каталог"),
    Profile("Профиль"),
}

@Composable
fun HomeScreen(
    onOpenTrip: (String) -> Unit,
    onCreateTrip: () -> Unit,
    onPlan: () -> Unit,
    onOpenPlace: (String) -> Unit,
    onModeratorPanel: () -> Unit,
    onAdminPanel: () -> Unit,
) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = HomeTab.entries[tabIndex]
    FirstRunNotificationPrompt()
    Scaffold(
        bottomBar = {
            NavigationBar {
                HomeTab.entries.forEachIndexed { index, item ->
                    NavigationBarItem(
                        selected = index == tabIndex,
                        onClick = { tabIndex = index },
                        icon = {
                            Icon(
                                when (item) {
                                    HomeTab.Trips -> Icons.Default.DateRange
                                    HomeTab.Catalog -> Icons.Default.Place
                                    HomeTab.Profile -> Icons.Default.Person
                                },
                                contentDescription = null,
                            )
                        },
                        label = { Text(item.title) },
                    )
                }
            }
        },
    ) { padding ->
        // Вкладки рисуют собственные верхние панели, поэтому учитывается только нижний отступ.
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            when (tab) {
                HomeTab.Trips -> TripsTab(onOpenTrip, onCreateTrip, onPlan)
                HomeTab.Catalog -> CatalogTab(onOpenPlace)
                HomeTab.Profile -> ProfileTab(onModeratorPanel, onAdminPanel)
            }
        }
    }
}

/**
 * При первом входе на устройстве один раз спрашивает разрешение на уведомления и,
 * если его дали, включает напоминания. Дальше ими управляет переключатель в профиле.
 */
@Composable
private fun FirstRunNotificationPrompt() {
    val push = AppGraph.instance.push
    val scope = rememberCoroutineScope()
    val requestPermission = rememberNotificationPermissionRequest { granted ->
        if (granted) scope.launch { runCatching { push.enable() } }
    }
    LaunchedEffect(Unit) {
        if (push.available && !push.asked) {
            push.asked = true
            requestPermission()
        } else {
            // Напоминания уже включены: обновляем регистрацию — мог смениться часовой пояс.
            runCatching { push.syncRegistration() }
        }
    }
}

// --- Поездки ---

class TripsViewModel : ViewModel() {
    private val graph = AppGraph.instance

    /** null — список ещё читается из базы. */
    val trips = graph.trips.observeTrips().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val sync = graph.sync.state

    var refreshing by mutableStateOf(false)
        private set

    /** Номер попытки обновления: при повторе скелетон и его таймер начинаются заново. */
    var attempt by mutableStateOf(0)
        private set

    fun refresh() {
        attempt++
        viewModelScope.launch {
            refreshing = true
            graph.sync.syncNow()
            refreshing = false
        }
    }
}

@Composable
private fun TripsTab(
    onOpenTrip: (String) -> Unit,
    onCreateTrip: () -> Unit,
    onPlan: () -> Unit,
    model: TripsViewModel = viewModel { TripsViewModel() },
) {
    val trips by model.trips.collectAsStateWithLifecycle()
    val sync by model.sync.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Поездки") },
                actions = {
                    if (sync.running) {
                        CircularProgressIndicator(Modifier.padding(end = 12.dp).size(20.dp), strokeWidth = 2.dp)
                    }
                    IconButton(onClick = onPlan) {
                        Icon(Icons.Default.Star, contentDescription = "Подобрать маршрут")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onCreateTrip,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Новая поездка") },
            )
        },
        contentWindowInsets = TabInsets,
    ) { padding ->
        val list = trips
        if (list == null) {
            // Список ещё читается из базы устройства.
            SkeletonOrProblem(
                problem = Problem("Не удалось прочитать поездки", "Перезапустите приложение"),
                modifier = Modifier.padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
            ) { TripCardsSkeleton() }
        } else {
            PullToRefreshBox(
                isRefreshing = model.refreshing,
                onRefresh = model::refresh,
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Над непустым списком ошибка синхронизации показывается строкой;
                    // при пустом о ней скажет экран проблемы ниже.
                    sync.error?.takeIf { list.isNotEmpty() }?.let { error ->
                        item(key = "sync-error") {
                            Text(
                                "Не удалось синхронизировать: $error",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    items(list, key = { it.trip.id }) { summary ->
                        TripCard(summary, onClick = { onOpenTrip(summary.trip.id) })
                    }
                    if (list.isEmpty()) {
                        // Поездок нет: они могут ещё приехать с сервера, поэтому сначала скелетон.
                        item(key = "empty") {
                            val syncError = sync.error
                            SkeletonOrProblem(
                                problem = if (syncError != null) {
                                    Problem("Не удалось загрузить поездки", syncError, "Повторить" to model::refresh)
                                } else {
                                    Problem(
                                        "Поездок пока нет",
                                        "Создайте поездку кнопкой «Новая поездка» или подберите маршрут — звёздочка вверху экрана",
                                    )
                                },
                                resetKey = model.attempt,
                            ) { TripCardsSkeleton() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TripCardsSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(3) { TripCardSkeleton() }
    }
}

@Composable
private fun TripCard(summary: TripSummary, onClick: () -> Unit) {
    val trip = summary.trip
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(trip.title, style = MaterialTheme.typography.titleMedium)
            Text(
                formatDateRange(parseDate(trip.startDate), parseDate(trip.endDate)),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (summary.itemsCount > 0) {
                Text(
                    placesCount(summary.itemsCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// --- Профиль ---

class ProfileViewModel : ViewModel() {
    private val graph = AppGraph.instance

    val user = graph.session.user
    val sync = graph.sync.state
    val serverUrl: String get() = graph.session.serverUrl

    var categories by mutableStateOf<List<Category>>(emptyList())
        private set

    /** true, пока справочник категорий запрашивается. */
    var categoriesLoading by mutableStateOf(true)
        private set
    var message by mutableStateOf<String?>(null)

    /** Текст ошибки, если справочник категорий получить не удалось. */
    var categoriesError by mutableStateOf<String?>(null)
        private set

    /** Номер попытки загрузки категорий: при повторе скелетон начинается заново. */
    var attempt by mutableStateOf(0)
        private set

    init {
        loadCategories()
        viewModelScope.launch {
            // Роль и интересы могли измениться на другом устройстве; без сети остаётся сохранённый профиль.
            runCatching { graph.auth.refreshProfile() }
        }
    }

    fun loadCategories() {
        attempt++
        categoriesLoading = true
        categoriesError = null
        viewModelScope.launch {
            runCatching { graph.catalog.categories() }
                .onSuccess { categories = it }
                .onFailure { categoriesError = it.userMessage() }
            categoriesLoading = false
        }
    }

    fun toggleInterest(slug: String) {
        val current = user.value?.interests ?: return
        val updated = if (slug in current) current - slug else current + slug
        viewModelScope.launch {
            runCatching { graph.auth.updateInterests(updated) }.onFailure { message = it.userMessage() }
        }
    }

    fun syncNow() {
        viewModelScope.launch { graph.sync.syncNow() }
    }

    // --- Уведомления ---

    val pushAvailable: Boolean get() = graph.push.available
    val pushEnabled = graph.push.enabled

    /** true, пока устройство регистрируется на сервере или снимается с регистрации. */
    var pushBusy by mutableStateOf(false)
        private set

    fun setPush(enabled: Boolean) {
        viewModelScope.launch {
            pushBusy = true
            runCatching { if (enabled) graph.push.enable() else graph.push.disable() }
                .onFailure { message = it.userMessage() }
            pushBusy = false
        }
    }

    fun onNotificationsDenied() {
        message = "Уведомления запрещены. Разрешить их можно в настройках телефона"
    }

    fun logout() {
        viewModelScope.launch { graph.auth.logout() }
    }
}

@Composable
private fun ProfileTab(
    onModeratorPanel: () -> Unit,
    onAdminPanel: () -> Unit,
    model: ProfileViewModel = viewModel { ProfileViewModel() },
) {
    val user by model.user.collectAsStateWithLifecycle()
    val sync by model.sync.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(model.message, snackbar) { model.message = null }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Профиль") }) },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = TabInsets,
    ) { padding ->
        val current = user ?: return@Scaffold
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text(current.displayName, style = MaterialTheme.typography.headlineSmall)
                Text(current.email, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Интересы", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Учитываются при подборе маршрута",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (model.categories.isEmpty()) {
                    SkeletonOrProblem(
                        problem = categoriesProblem(model.categoriesLoading, model.categoriesError, model::loadCategories),
                        resetKey = model.attempt,
                    ) { ChipsSkeleton(count = 8) }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (category in model.categories) {
                            FilterChip(
                                selected = category.slug in current.interests,
                                onClick = { model.toggleInterest(category.slug) },
                                label = { Text(category.name) },
                            )
                        }
                    }
                }
            }

            // На платформе без push-уведомлений раздела нет.
            if (model.pushAvailable) {
                val pushEnabled by model.pushEnabled.collectAsStateWithLifecycle()
                val requestPermission = rememberNotificationPermissionRequest { granted ->
                    if (granted) model.setPush(true) else model.onNotificationsDenied()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Напоминания", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Перед началом пунктов расписания, у которых задано время",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = pushEnabled,
                        onCheckedChange = { wanted -> if (wanted) requestPermission() else model.setPush(false) },
                        enabled = !model.pushBusy,
                    )
                }
            }

            // Раздел видят только те, кому роль даёт права: модератор — свою панель,
            // администратор — обе.
            if (current.canEditCatalog) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Управление", style = MaterialTheme.typography.titleMedium)
                    current.knownRole?.let { role ->
                        Text(
                            "Ваша роль: ${role.title.lowercase()}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = onModeratorPanel) { Text("Панель модератора") }
                    if (current.isAdmin) {
                        OutlinedButton(onClick = onAdminPanel) { Text("Панель администратора") }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Синхронизация", style = MaterialTheme.typography.titleMedium)
                Text("Сервер: ${model.serverUrl}", style = MaterialTheme.typography.bodyMedium)
                sync.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = model::syncNow, enabled = !sync.running) {
                    Text(if (sync.running) "Синхронизация…" else "Синхронизировать сейчас")
                }
            }

            OutlinedButton(onClick = model::logout) {
                Text("Выйти из аккаунта")
            }
        }
    }
}

/** Почему нет списка категорий: ещё грузится, не загрузился или каталог пуст. */
fun categoriesProblem(loading: Boolean, error: String?, onRetry: () -> Unit): Problem = when {
    loading -> slowLoadingProblem("Категории загружаются слишком долго", onRetry)
    error != null -> Problem("Не удалось загрузить категории", error, "Повторить" to onRetry)
    else -> Problem("В каталоге пока нет категорий")
}
