package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.MapPreferences
import com.tripplanner.data.MapStyle
import com.tripplanner.data.PushRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.data.SyncManager
import com.tripplanner.model.Category
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.User
import com.tripplanner.res.Res
import com.tripplanner.res.categories_empty
import com.tripplanner.res.categories_failed
import com.tripplanner.res.categories_slow
import com.tripplanner.res.map_style
import com.tripplanner.res.map_style_choose
import com.tripplanner.res.map_style_hint
import com.tripplanner.res.profile_admin_panel
import com.tripplanner.res.profile_interests
import com.tripplanner.res.profile_interests_hint
import com.tripplanner.res.profile_logout
import com.tripplanner.res.profile_management
import com.tripplanner.res.profile_moderator_panel
import com.tripplanner.res.profile_notifications_denied
import com.tripplanner.res.profile_reminders
import com.tripplanner.res.profile_reminders_hint
import com.tripplanner.res.profile_role
import com.tripplanner.res.profile_server
import com.tripplanner.res.profile_sync
import com.tripplanner.res.profile_sync_now
import com.tripplanner.res.profile_syncing
import com.tripplanner.res.tab_profile
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

data class ProfileState(
    val user: User? = null,
    val serverUrl: String,
    val categories: Load<List<Category>> = Load(),
    val syncing: Boolean = false,
    val syncError: UiText? = null,
    /** На платформе без push-уведомлений раздела напоминаний нет. */
    val pushAvailable: Boolean = false,
    val pushEnabled: Boolean = false,
    /** true, пока устройство регистрируется на сервере или снимается с регистрации. */
    val pushBusy: Boolean = false,
    val mapStyle: MapStyle = MapStyle.Standard,
    /** Что показать на образце при выборе вида карты; null — показать нечего, каталог недоступен. */
    val mapPreview: GeoPoint? = null,
    val message: UiText? = null,
)

class ProfileViewModel(
    private val auth: AuthRepository,
    private val catalog: CatalogRepository,
    private val push: PushRepository,
    private val sync: SyncManager,
    private val mapPreferences: MapPreferences,
    session: SessionStore,
) : StateViewModel<ProfileState>(
    ProfileState(user = session.user.value, serverUrl = session.serverUrl, pushAvailable = push.available),
) {
    init {
        viewModelScope.launch { session.user.collect { user -> update { it.copy(user = user) } } }
        viewModelScope.launch {
            sync.state.collect { s -> update { it.copy(syncing = s.running, syncError = s.error?.toUiText()) } }
        }
        viewModelScope.launch { push.enabled.collect { on -> update { it.copy(pushEnabled = on) } } }
        viewModelScope.launch { mapPreferences.style.collect { style -> update { it.copy(mapStyle = style) } } }
        // Образец карты рисуется над самым насыщенным городом каталога.
        viewModelScope.launch {
            val city = runCatching { catalog.cities() }.getOrNull()?.firstOrNull() ?: return@launch
            update { it.copy(mapPreview = GeoPoint(city.lat, city.lon)) }
        }
        loadCategories()
        // Роль и интересы могли измениться на другом устройстве; без сети остаётся сохранённый профиль.
        viewModelScope.launch { runCatching { auth.refreshProfile() } }
    }

    fun loadCategories() {
        update { it.copy(categories = it.categories.retry()) }
        launch(onError = { e -> update { it.copy(categories = it.categories.failed(e.toUiText())) } }) {
            val loaded = catalog.categories()
            update { it.copy(categories = it.categories.ready(loaded)) }
        }
    }

    fun toggleInterest(slug: String) {
        val interests = current.user?.interests ?: return
        val updated = if (slug in interests) interests - slug else interests + slug
        launch(::showError) { auth.updateInterests(updated) }
    }

    fun syncNow() {
        viewModelScope.launch { sync.syncNow() }
    }

    fun setPush(enabled: Boolean) {
        update { it.copy(pushBusy = true) }
        launch(onError = { e -> update { it.copy(pushBusy = false, message = e.toUiText()) } }) {
            if (enabled) push.enable() else push.disable()
            update { it.copy(pushBusy = false) }
        }
    }

    fun setMapStyle(style: MapStyle) = mapPreferences.setStyle(style)

    fun onNotificationsDenied() = update { it.copy(message = uiText(Res.string.profile_notifications_denied)) }

    fun messageShown() = update { it.copy(message = null) }

    fun logout() {
        viewModelScope.launch { auth.logout() }
    }

    private fun showError(error: Throwable) = update { it.copy(message = error.toUiText()) }
}

@Composable
internal fun ProfileTab(
    onModeratorPanel: () -> Unit,
    onAdminPanel: () -> Unit,
    model: ProfileViewModel = viewModel {
        with(AppGraph.instance) { ProfileViewModel(auth, catalog, push, sync, mapPreferences, session) }
    },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    var choosingMapStyle by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(Res.string.tab_profile)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = TabInsets,
    ) { padding ->
        val user = state.user ?: return@Scaffold
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text(user.displayName, style = MaterialTheme.typography.headlineSmall)
                Text(user.email, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Section(stringResource(Res.string.profile_interests), stringResource(Res.string.profile_interests_hint)) {
                val categories = state.categories.value
                if (categories.isNullOrEmpty()) {
                    SkeletonOrProblem(
                        problem = categoriesProblem(state.categories, model::loadCategories),
                        resetKey = state.categories.attempt,
                    ) { ChipsSkeleton(count = 8) }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (category in categories) {
                            FilterChip(
                                selected = category.slug in user.interests,
                                onClick = { model.toggleInterest(category.slug) },
                                label = { Text(category.name) },
                            )
                        }
                    }
                }
            }

            if (state.pushAvailable) {
                val requestPermission = rememberNotificationPermissionRequest { granted ->
                    if (granted) model.setPush(true) else model.onNotificationsDenied()
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(Res.string.profile_reminders), style = MaterialTheme.typography.titleMedium)
                        Hint(stringResource(Res.string.profile_reminders_hint))
                    }
                    Switch(
                        checked = state.pushEnabled,
                        onCheckedChange = { wanted -> if (wanted) requestPermission() else model.setPush(false) },
                        enabled = !state.pushBusy,
                    )
                }
            }

            Section(stringResource(Res.string.map_style), stringResource(Res.string.map_style_hint)) {
                OutlinedButton(onClick = { choosingMapStyle = true }) { Text(stringResource(state.mapStyle.title)) }
            }

            // Раздел видят только те, кому роль даёт права: модератор — свою панель,
            // администратор — обе.
            if (user.canEditCatalog) {
                val role = user.knownRole?.let { stringResource(it.title).lowercase() }
                Section(
                    stringResource(Res.string.profile_management),
                    role?.let { stringResource(Res.string.profile_role, it) },
                ) {
                    OutlinedButton(onClick = onModeratorPanel) {
                        Text(stringResource(Res.string.profile_moderator_panel))
                    }
                    if (user.isAdmin) {
                        OutlinedButton(onClick = onAdminPanel) { Text(stringResource(Res.string.profile_admin_panel)) }
                    }
                }
            }

            Section(stringResource(Res.string.profile_sync), stringResource(Res.string.profile_server, state.serverUrl)) {
                state.syncError?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = model::syncNow, enabled = !state.syncing) {
                    Text(
                        stringResource(if (state.syncing) Res.string.profile_syncing else Res.string.profile_sync_now),
                    )
                }
            }

            OutlinedButton(onClick = model::logout) { Text(stringResource(Res.string.profile_logout)) }
        }
    }

    if (choosingMapStyle) {
        MapStyleDialog(
            title = stringResource(Res.string.map_style),
            confirmLabel = stringResource(Res.string.map_style_choose),
            initial = state.mapStyle,
            preview = listOfNotNull(state.mapPreview?.let { MapMarker("preview", it.lat, it.lon) }),
            onDismiss = { choosingMapStyle = false },
            onConfirm = { style ->
                choosingMapStyle = false
                model.setMapStyle(style)
            },
        )
    }
}

/** Почему нет списка категорий: ещё грузится, не загрузился или каталог пуст. */
@Composable
internal fun categoriesProblem(categories: Load<List<Category>>, onRetry: () -> Unit): Problem =
    if (categories.value != null) {
        Problem(stringResource(Res.string.categories_empty))
    } else {
        categories.problem(Res.string.categories_slow, Res.string.categories_failed, onRetry)
    }
