package com.tripplanner.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.PushRepository
import com.tripplanner.data.SessionStore
import com.tripplanner.res.Res
import com.tripplanner.res.tab_catalog
import com.tripplanner.res.tab_map
import com.tripplanner.res.tab_profile
import com.tripplanner.res.tab_trips
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class HomeTab(val title: StringResource) {
    Trips(Res.string.tab_trips),
    Catalog(Res.string.tab_catalog),
    Map(Res.string.tab_map),
    Profile(Res.string.tab_profile),
}

@Composable
fun HomeScreen(
    onOpenTrip: (String) -> Unit,
    onCreateTrip: () -> Unit,
    onOpenPlace: (String) -> Unit,
    onModeratorPanel: () -> Unit,
    onAdminPanel: () -> Unit,
    onSignIn: () -> Unit,
) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = HomeTab.entries[tabIndex]
    val titles = HomeTab.entries.map { stringResource(it.title) }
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
                                    HomeTab.Catalog -> Icons.AutoMirrored.Filled.List
                                    HomeTab.Map -> Icons.Default.Place
                                    HomeTab.Profile -> Icons.Default.Person
                                },
                                contentDescription = null,
                            )
                        },
                        label = { Text(titles[index], Modifier.padding(horizontal = 4.dp).keepWordsWhole(titles)) },
                    )
                }
            }
        },
    ) { padding ->
        // Вкладки рисуют собственные верхние панели, поэтому учитывается только нижний отступ.
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            when (tab) {
                HomeTab.Trips -> TripsTab(onOpenTrip, onCreateTrip)
                HomeTab.Catalog -> CatalogTab(onOpenPlace)
                HomeTab.Map -> MapTab(onOpenPlace)
                HomeTab.Profile -> ProfileTab(onModeratorPanel, onAdminPanel, onSignIn)
            }
        }
    }
}

/** Первый запрос разрешения на уведомления и поддержание регистрации устройства. */
class NotificationPromptViewModel(private val push: PushRepository, session: SessionStore) : ViewModel() {
    /** Кто вошёл; null — гость. Напоминания есть только у вошедшего. */
    val userId: StateFlow<String?> =
        session.user.map { it?.id }.stateIn(viewModelScope, SharingStarted.Eagerly, session.user.value?.id)

    /**
     * Вызывается при появлении главного экрана и после входа в аккаунт.
     *
     * @return true — разрешение ещё не спрашивали, пора показать системный запрос
     */
    fun shouldAsk(): Boolean {
        // Гостю напоминать не о чем: его поездок на сервере нет.
        if (!push.signedIn) return false
        if (push.available && !push.asked) {
            push.asked = true
            return true
        }
        // Напоминания уже включены: обновляем регистрацию — мог смениться часовой пояс.
        viewModelScope.launch { runCatching { push.syncRegistration() } }
        return false
    }

    fun onPermission(granted: Boolean) {
        if (granted) viewModelScope.launch { runCatching { push.enable() } }
    }
}

/**
 * При первом входе в аккаунт на устройстве один раз спрашивает разрешение на уведомления и,
 * если его дали, включает напоминания. Дальше ими управляет переключатель в профиле.
 */
@Composable
private fun FirstRunNotificationPrompt(
    model: NotificationPromptViewModel = viewModel {
        with(AppGraph.instance) { NotificationPromptViewModel(push, session) }
    },
) {
    val requestPermission = rememberNotificationPermissionRequest(model::onPermission)
    val userId by model.userId.collectAsStateWithLifecycle()
    LaunchedEffect(userId) {
        if (model.shouldAsk()) requestPermission()
    }
}
