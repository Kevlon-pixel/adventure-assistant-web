package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.ApiException
import com.tripplanner.data.AuthRepository
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.DEFAULT_REMINDER_LEAD_MIN
import com.tripplanner.data.MapPreferences
import com.tripplanner.data.MapStyle
import com.tripplanner.data.PushRepository
import com.tripplanner.data.REMINDER_LEAD_OPTIONS
import com.tripplanner.data.SessionStore
import com.tripplanner.data.TripRepository
import com.tripplanner.data.withoutDeleted
import com.tripplanner.model.Category
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.TripSummary
import com.tripplanner.model.User
import com.tripplanner.model.UserRole
import com.tripplanner.model.archived
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.archive_title
import com.tripplanner.res.categories_empty
import com.tripplanner.res.categories_failed
import com.tripplanner.res.categories_slow
import com.tripplanner.res.map_style
import com.tripplanner.res.map_style_choose
import com.tripplanner.res.profile_admin_panel
import com.tripplanner.res.profile_admin_panel_hint
import com.tripplanner.res.profile_guest_hint
import com.tripplanner.res.profile_guest_title
import com.tripplanner.res.profile_interests
import com.tripplanner.res.profile_interests_hint
import com.tripplanner.res.profile_logout
import com.tripplanner.res.profile_management
import com.tripplanner.res.profile_moderator_panel
import com.tripplanner.res.profile_moderator_panel_hint
import com.tripplanner.res.profile_notifications_denied
import com.tripplanner.res.profile_reminder_lead
import com.tripplanner.res.profile_reminders
import com.tripplanner.res.profile_reminders_when
import com.tripplanner.res.profile_settings
import com.tripplanner.res.profile_sign_in
import com.tripplanner.res.reminder_lead_option
import com.tripplanner.res.tab_profile
import com.tripplanner.res.tab_trips
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteOption
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteSnackbarHost
import com.tripplanner.ui.kit.RouteSwitchRow
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.SectionTitle
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

/**
 * @property user null — гость: пользуется приложением без входа
 * @property interests интересы вошедшего из профиля либо гостя — с устройства
 */
data class ProfileState(
    val user: User? = null,
    val interests: List<String> = emptyList(),
    val categories: Load<List<Category>> = Load(),
    /** На платформе без push-уведомлений раздела напоминаний нет. */
    val pushAvailable: Boolean = false,
    val pushEnabled: Boolean = false,
    /** true, пока устройство регистрируется на сервере или снимается с регистрации. */
    val pushBusy: Boolean = false,
    /** За сколько минут до начала пункта приходит напоминание. */
    val reminderLeadMin: Int = DEFAULT_REMINDER_LEAD_MIN,
    val mapStyle: MapStyle = MapStyle.Standard,
    /** Что показать на образце при выборе вида карты; null — показать нечего, каталог недоступен. */
    val mapPreview: GeoPoint? = null,
    /** true, пока правки отправляются перед выходом и вход завершается. */
    val loggingOut: Boolean = false,
    /** Отправить удалось не всё: выйти можно, только согласившись потерять остальное. */
    val confirmingDiscard: Boolean = false,
    /** Поездки, которые закончились раньше этого дня, лежат в архиве. */
    val today: LocalDate,
    val trips: List<TripSummary> = emptyList(),
    val message: UiText? = null,
) {
    /** Сколько поездок в архиве. */
    val archivedCount: Int get() = trips.archived(today).size
}

class ProfileViewModel(
    private val auth: AuthRepository,
    private val catalog: CatalogRepository,
    private val push: PushRepository,
    private val mapPreferences: MapPreferences,
    session: SessionStore,
    trips: TripRepository,
    today: LocalDate = today(),
) : StateViewModel<ProfileState>(
    ProfileState(
        user = session.user.value,
        interests = auth.currentInterests,
        pushAvailable = push.available,
        reminderLeadMin = push.leadMin.value,
        today = today,
    ),
) {
    /** Выбор, который ещё не сохранён; null — показаны действительные интересы. */
    private var wantedInterests: List<String>? = null
    private var savingInterests: Job? = null

    init {
        viewModelScope.launch {
            session.user.collect { user ->
                // Пользователь сменился: несохранённый выбор прежнего новому не достаётся.
                if (user?.id != current.user?.id) {
                    wantedInterests = null
                    update { it.copy(interests = auth.currentInterests) }
                }
                update { it.copy(user = user) }
            }
        }
        viewModelScope.launch {
            // Поток может отдать промежуточный список уже после сохранения следующего, поэтому
            // он только сообщает об изменении, а берутся действующие интересы.
            auth.interests.collect { if (wantedInterests == null) update { it.copy(interests = auth.currentInterests) } }
        }
        viewModelScope.launch { trips.observeTrips().collect { list -> update { it.copy(trips = list) } } }
        viewModelScope.launch { push.enabled.collect { on -> update { it.copy(pushEnabled = on) } } }
        viewModelScope.launch { push.leadMin.collect { lead -> update { it.copy(reminderLeadMin = lead) } } }
        viewModelScope.launch { mapPreferences.style.collect { style -> update { it.copy(mapStyle = style) } } }
        // Образец карты рисуется над самым насыщенным городом каталога.
        viewModelScope.launch {
            val city = runCatching { catalog.cities() }.getOrNull()?.firstOrNull() ?: return@launch
            update { it.copy(mapPreview = GeoPoint(city.lat, city.lon)) }
        }
        loadCategories()
        // Категории правили либо приложение перешло на другой сервер — справочник устарел.
        viewModelScope.launch { catalog.version.drop(1).collect { loadCategories() } }
        // Роль и интересы могли измениться на другом устройстве; без сети остаётся сохранённый профиль.
        if (session.user.value != null) viewModelScope.launch { runCatching { auth.refreshProfile() } }
    }

    fun loadCategories() {
        update { it.copy(categories = it.categories.retry()) }
        launch(onError = { e -> update { it.copy(categories = it.categories.failed(e.toUiText())) } }) {
            val loaded = catalog.categories()
            update { it.copy(categories = it.categories.ready(loaded)) }
        }
    }

    /**
     * Выбор виден сразу, а сохраняется по одному запросу за раз: следующий уходит с последним
     * выбором, поэтому быстрые нажатия друг друга не затирают.
     */
    fun toggleInterest(slug: String) {
        val interests = current.interests
        val updated = if (slug in interests) interests - slug else interests + slug
        wantedInterests = updated
        update { it.copy(interests = updated) }
        if (savingInterests?.isActive != true) savingInterests = viewModelScope.launch { saveInterests() }
    }

    private suspend fun saveInterests() {
        while (true) {
            val wanted = wantedInterests ?: return
            val failure = try {
                auth.updateInterests(wanted.withoutDeleted(current.categories.value))
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            // Пока шёл запрос, выбор изменили: важен только последний.
            if (wantedInterests != wanted) continue
            wantedInterests = null
            update { it.copy(interests = auth.currentInterests) }
            if (failure != null) {
                showError(failure)
                // Выбранную категорию могли только что удалить: свежий справочник её отсеет.
                if (failure is ApiException && failure.status == STATUS_INVALID) loadCategories()
            }
            return
        }
    }

    fun setPush(enabled: Boolean) {
        update { it.copy(pushBusy = true) }
        launch(onError = { e -> update { it.copy(pushBusy = false, message = e.toUiText()) } }) {
            if (enabled) push.enable() else push.disable()
            update { it.copy(pushBusy = false) }
        }
    }

    fun setReminderLead(minutes: Int) {
        if (minutes == current.reminderLeadMin) return
        update { it.copy(pushBusy = true) }
        launch(onError = { e -> update { it.copy(pushBusy = false, message = e.toUiText()) } }) {
            push.setLead(minutes)
            update { it.copy(pushBusy = false) }
        }
    }

    fun setMapStyle(style: MapStyle) = mapPreferences.setStyle(style)

    fun onNotificationsDenied() = update { it.copy(message = uiText(Res.string.profile_notifications_denied)) }

    /** Экран снова виден: пока его не было, часть поездок могла закончиться. */
    fun setToday(today: LocalDate) = update { it.copy(today = today) }

    fun messageShown() = update { it.copy(message = null) }

    /** @param discardUnsent пользователь согласился потерять неотправленные правки */
    fun logout(discardUnsent: Boolean = false) {
        if (current.loggingOut) return
        update { it.copy(loggingOut = true, confirmingDiscard = false) }
        launch(onError = { e -> update { it.copy(loggingOut = false, message = e.toUiText()) } }) {
            val done = auth.logout(discardUnsent)
            update { it.copy(loggingOut = false, confirmingDiscard = !done) }
        }
    }

    fun stay() = update { it.copy(confirmingDiscard = false) }

    private fun showError(error: Throwable) = update { it.copy(message = error.toUiText()) }

    private companion object {
        const val STATUS_INVALID = 422
    }
}

/**
 * Профиль. Сверху — кто пользуется приложением (либо приглашение войти), ниже группы:
 * архив поездок, интересы, настройки, управление для модератора и администратора. Выход — в самом низу
 * и неброский: это редкое действие, спорить с остальными оно не должно.
 */
@Composable
internal fun ProfileTab(
    onArchive: () -> Unit,
    onModeratorPanel: () -> Unit,
    onAdminPanel: () -> Unit,
    onSignIn: () -> Unit,
    model: ProfileViewModel = viewModel {
        with(AppGraph.instance) { ProfileViewModel(auth, catalog, push, mapPreferences, session, trips) }
    },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    TodayEffect(model, model::setToday)
    var choosingMapStyle by rememberSaveable { mutableStateOf(false) }
    var choosingReminderLead by rememberSaveable { mutableStateOf(false) }
    val user = state.user

    Scaffold(
        topBar = { RouteHeader(stringResource(Res.string.tab_profile)) },
        snackbarHost = { RouteSnackbarHost(snackbar) },
        contentWindowInsets = TabInsets,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (user == null) GuestHeader(onSignIn) else AccountHeader(user)

            RowGroup(stringResource(Res.string.tab_trips)) {
                RouteRow(
                    title = stringResource(Res.string.archive_title),
                    onClick = onArchive,
                    icon = RouteIcons.Archive,
                    tile = true,
                    arrow = true,
                    trailing = { if (state.archivedCount > 0) Text("${state.archivedCount}", style = RouteText.t4Bold) },
                )
            }

            RowGroup(stringResource(Res.string.profile_interests), stringResource(Res.string.profile_interests_hint)) {
                Interests(state, model)
            }

            RowGroup(stringResource(Res.string.profile_settings)) {
                // Напоминает сервер по расписанию поездки, поэтому у гостя напоминаний нет.
                if (state.pushAvailable && user != null) {
                    val requestPermission = rememberNotificationPermissionRequest { granted ->
                        if (granted) model.setPush(true) else model.onNotificationsDenied()
                    }
                    RouteSwitchRow(
                        title = stringResource(Res.string.profile_reminders),
                        checked = state.pushEnabled,
                        onChange = { wanted -> if (wanted) requestPermission() else model.setPush(false) },
                        subtitle = stringResource(
                            Res.string.profile_reminders_when, formatDuration(state.reminderLeadMin),
                        ),
                        icon = RouteIcons.Bell,
                        enabled = !state.pushBusy,
                    )
                    // Срок выбирают, когда напоминания включены: у выключенных настраивать нечего.
                    if (state.pushEnabled) {
                        RouteRow(
                            title = stringResource(Res.string.profile_reminder_lead),
                            onClick = { choosingReminderLead = true },
                            subtitle = stringResource(
                                Res.string.reminder_lead_option, formatDuration(state.reminderLeadMin),
                            ),
                            icon = RouteIcons.Clock,
                            tile = true,
                            enabled = !state.pushBusy,
                            arrow = true,
                        )
                    }
                }
                RouteRow(
                    title = stringResource(Res.string.map_style),
                    onClick = { choosingMapStyle = true },
                    subtitle = stringResource(state.mapStyle.title),
                    icon = RouteIcons.Map,
                    tile = true,
                    arrow = true,
                )
            }

            // Раздел видят только те, кому роль даёт права: модератор — свою панель,
            // администратор — обе.
            if (user != null && user.canEditCatalog) {
                RowGroup(stringResource(Res.string.profile_management)) {
                    RouteRow(
                        title = stringResource(Res.string.profile_moderator_panel),
                        onClick = onModeratorPanel,
                        subtitle = stringResource(Res.string.profile_moderator_panel_hint),
                        icon = RouteIcons.Edit,
                        tile = true,
                        arrow = true,
                    )
                    if (user.isAdmin) {
                        RouteRow(
                            title = stringResource(Res.string.profile_admin_panel),
                            onClick = onAdminPanel,
                            subtitle = stringResource(Res.string.profile_admin_panel_hint),
                            icon = RouteIcons.Settings,
                            tile = true,
                            arrow = true,
                        )
                    }
                }
            }

            if (user != null) {
                RouteTextButton(
                    text = stringResource(Res.string.profile_logout),
                    onClick = { model.logout() },
                    modifier = Modifier.padding(horizontal = ScreenPadding),
                    danger = true,
                    enabled = !state.loggingOut,
                )
            }
        }
    }

    if (state.confirmingDiscard) {
        UnsentEditsDialog(onStay = model::stay, onDiscard = { model.logout(discardUnsent = true) })
    }

    if (choosingReminderLead) {
        val close = { choosingReminderLead = false }
        RouteDialog(
            title = stringResource(Res.string.profile_reminder_lead),
            onDismiss = close,
            confirm = null,
            dismiss = DialogAction(stringResource(Res.string.action_cancel), onClick = close),
        ) {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (minutes in REMINDER_LEAD_OPTIONS) {
                    RouteOption(
                        title = stringResource(Res.string.reminder_lead_option, formatDuration(minutes)),
                        selected = minutes == state.reminderLeadMin,
                        onClick = {
                            close()
                            model.setReminderLead(minutes)
                        },
                    )
                }
            }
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

/** Группа экрана настроек: заголовок, необязательное пояснение и строки до краёв экрана. */
@Composable
internal fun RowGroup(title: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title, Modifier.padding(horizontal = ScreenPadding), hint)
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

/** Шапка вошедшего: плитка с первой буквой имени, имя, почта и роль, если она даёт права. */
@Composable
private fun AccountHeader(user: User) {
    val colors = LocalRouteColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier.size(48.dp).background(colors.act, RouteShapes.Card),
            contentAlignment = Alignment.Center,
        ) {
            Text(user.displayName.trim().take(1).uppercase(), style = RouteText.t2, color = colors.onAct)
        }
        Column(Modifier.weight(1f)) {
            RouteTitle(user.displayName, style = RouteText.t3)
            Text(user.email, style = RouteText.t5, color = colors.mut)
            // У обычного пользователя роль не показывается: сообщать ему нечего.
            user.knownRole?.takeIf { it != UserRole.User }?.let { role ->
                Text(stringResource(role.title), style = RouteText.t5Bold)
            }
        }
    }
}

/** Шапка гостя: входить необязательно, но только вход сохранит поездки вне устройства. */
@Composable
private fun GuestHeader(onSignIn: () -> Unit) {
    val colors = LocalRouteColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding)
            .background(colors.soft, RouteShapes.Card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RouteTitle(stringResource(Res.string.profile_guest_title), style = RouteText.t3)
        Hint(stringResource(Res.string.profile_guest_hint))
        // Единственная залитая кнопка на экране: главное действие для гостя.
        RouteButton(stringResource(Res.string.profile_sign_in), onSignIn, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Interests(state: ProfileState, model: ProfileViewModel) {
    val categories = state.categories.value
    Box(Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp)) {
        if (categories.isNullOrEmpty()) {
            SkeletonOrProblem(
                problem = categoriesProblem(state.categories, model::loadCategories),
                resetKey = state.categories.attempt,
            ) { ChipsSkeleton(count = 8) }
        } else {
            CategoryGroupChips(categories, state.interests, model::toggleInterest)
        }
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
