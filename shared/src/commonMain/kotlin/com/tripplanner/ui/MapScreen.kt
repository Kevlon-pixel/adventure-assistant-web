package com.tripplanner.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.MapArea
import com.tripplanner.model.Category
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.res.Res
import com.tripplanner.res.catalog_filter
import com.tripplanner.res.map_failed
import com.tripplanner.res.map_places_failed
import com.tripplanner.res.map_showing_part
import com.tripplanner.res.map_slow
import com.tripplanner.res.tab_map
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Где стоит карта: центр и масштаб. С этого положения она открывается при возврате на вкладку. */
data class MapCamera(val center: GeoPoint, val zoom: Double)

/**
 * @property camera где открыть карту; пока не известно — карта не показывается
 * @property places места на видимом участке, от самых известных
 * @property total сколько мест на участке всего: карта показывает не больше [MapViewModel.LIMIT]
 */
data class MapState(
    val camera: Load<MapCamera> = Load(),
    val categories: List<Category>? = null,
    val selected: Set<String> = emptySet(),
    val places: List<Place> = emptyList(),
    val total: Int = 0,
    val message: UiText? = null,
) {
    /** Часть мест на участке не поместилась: стоит приблизить карту. */
    val partial: Boolean get() = total > places.size
}

/**
 * Карта каталога: показывает места на том участке, на который смотрит пользователь.
 * Сдвинул или приблизил карту — места подгружаются для нового участка.
 */
class MapViewModel(private val catalog: CatalogRepository) : StateViewModel<MapState>(MapState()) {
    private var area: MapArea? = null
    private var loading: Job? = null

    // Пока места не удалось загрузить, о сбое сообщается один раз, а не на каждый сдвиг карты.
    private var failing = false

    init {
        load()
        // Каталог правили либо приложение перешло на другой сервер — показанное устарело.
        viewModelScope.launch {
            catalog.version.drop(1).collect {
                loadCategories()
                reload(debounce = false)
            }
        }
    }

    /** Определяет, где открыть карту: над самым насыщенным городом каталога. */
    fun load() {
        update { it.copy(camera = it.camera.retry()) }
        loadCategories()
        launch(onError = { e -> update { it.copy(camera = it.camera.failed(e.toUiText())) } }) {
            val city = catalog.cities().firstOrNull()
            // Каталог пуст — карта открывается над всем миром: показывать на ней пока нечего.
            val camera = if (city != null) MapCamera(GeoPoint(city.lat, city.lon), CITY_ZOOM) else WORLD
            update { it.copy(camera = it.camera.ready(camera)) }
        }
    }

    private fun loadCategories() {
        // Без категорий карта работает: кнопки фильтра просто нет.
        launch(onError = {}) {
            val loaded = catalog.categories()
            update { it.copy(categories = loaded) }
        }
    }

    /** Карта остановилась в новом положении. */
    fun onMove(center: GeoPoint, zoom: Double, visible: MapArea) {
        if (visible == area) return
        area = visible
        update { it.copy(camera = it.camera.ready(MapCamera(center, zoom))) }
        reload(debounce = true)
    }

    fun toggleCategory(slug: String) {
        update { it.copy(selected = if (slug in it.selected) it.selected - slug else it.selected + slug) }
        reload(debounce = false)
    }

    fun clearCategories() {
        if (current.selected.isEmpty()) return
        update { it.copy(selected = emptySet()) }
        reload(debounce = false)
    }

    fun messageShown() = update { it.copy(message = null) }

    private fun reload(debounce: Boolean) {
        val visible = area ?: return
        loading?.cancel()
        loading = launch(onError = {
            if (!failing) update { it.copy(message = uiText(Res.string.map_places_failed)) }
            failing = true
        }) {
            // Карту двигают рывками — запрос уходит, когда она постояла на месте.
            if (debounce) delay(MOVE_DEBOUNCE_MS)
            val page = catalog.searchArea(visible, current.selected, LIMIT)
            failing = false
            update { it.copy(places = page.items, total = page.total) }
        }
    }

    companion object {
        /** Больше мест на карте не показывается: их уже не различить, а запрос становится тяжёлым. */
        const val LIMIT = 200
        const val MOVE_DEBOUNCE_MS = 350L
        private const val CITY_ZOOM = 12.0
        private val WORLD = MapCamera(GeoPoint(0.0, 0.0), 1.0)
    }
}

/** Вкладка «Карта»: места каталога на карте, фильтр по категориям, нажатие на точку открывает место. */
@Composable
internal fun MapTab(
    onOpenPlace: (String) -> Unit,
    model: MapViewModel = viewModel { MapViewModel(AppGraph.instance.catalog) },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    var filtering by remember { mutableStateOf(false) }
    val categories = state.categories

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.tab_map)) },
                actions = {
                    // Без справочника категорий фильтровать не по чему — кнопки нет.
                    if (!categories.isNullOrEmpty()) {
                        BadgedBox(
                            badge = { if (state.selected.isNotEmpty()) Badge { Text("${state.selected.size}") } },
                            modifier = Modifier.padding(end = 12.dp),
                        ) {
                            FilledTonalIconButton(onClick = { filtering = true }) {
                                Icon(FilterIcon, contentDescription = stringResource(Res.string.catalog_filter))
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = TabInsets,
    ) { padding ->
        val camera = state.camera.value
        if (camera == null) {
            SkeletonOrProblem(
                problem = state.camera.problem(Res.string.map_slow, Res.string.map_failed, model::load),
                modifier = Modifier.padding(padding),
                resetKey = state.camera.attempt,
            ) { Bone(Modifier.fillMaxSize().padding(16.dp), CardShape) }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            SelectedCategories(categories.orEmpty(), state.selected, model::toggleCategory, model::clearCategories)
            if (state.selected.isNotEmpty()) Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxSize()) {
                // Положение карты запоминается один раз: дальше ею управляет пользователь,
                // а модель лишь узнаёт, куда он смотрит.
                val start = remember { camera }
                val explore = remember(model) { MapExplore(start.center, start.zoom, model::onMove) }
                PlannerMap(
                    markers = remember(state.places) { state.places.map { MapMarker(it.id, it.lat, it.lon) } },
                    explore = explore,
                    modifier = Modifier.fillMaxSize(),
                    onMarkerClick = onOpenPlace,
                )
                if (state.partial) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shadowElevation = 2.dp,
                        modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            stringResource(Res.string.map_showing_part, state.places.size, state.total),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }

    if (filtering) {
        CategoryFilterSheet(
            categories = categories.orEmpty(),
            selected = state.selected,
            onToggle = model::toggleCategory,
            onClear = model::clearCategories,
            onDismiss = { filtering = false },
        )
    }
}
