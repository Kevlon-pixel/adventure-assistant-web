package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.AreaRepository
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.TripRepository
import com.tripplanner.model.Area
import com.tripplanner.model.AreaStatus
import com.tripplanner.model.Category
import com.tripplanner.model.Destination
import com.tripplanner.model.Place
import com.tripplanner.model.Trip
import com.tripplanner.model.TripDestination
import com.tripplanner.res.Res
import com.tripplanner.res.action_done
import com.tripplanner.res.action_reset
import com.tripplanner.res.action_retry
import com.tripplanner.res.area_queue
import com.tripplanner.res.area_stage_details
import com.tripplanner.res.area_stage_places
import com.tripplanner.res.area_stage_saving
import com.tripplanner.res.catalog_added_to_trip
import com.tripplanner.res.catalog_all_cities
import com.tripplanner.res.catalog_by_interests
import com.tripplanner.res.catalog_by_interests_hint
import com.tripplanner.res.catalog_categories
import com.tripplanner.res.catalog_filter_count
import com.tripplanner.res.catalog_pick_for_day
import com.tripplanner.res.catalog_search_hint_short
import com.tripplanner.res.catalog_city_empty
import com.tripplanner.res.catalog_city_failed
import com.tripplanner.res.catalog_city_failed_partly
import com.tripplanner.res.catalog_city_loading
import com.tripplanner.res.catalog_city_loading_hint
import com.tripplanner.res.catalog_empty
import com.tripplanner.res.catalog_failed
import com.tripplanner.res.catalog_filter
import com.tripplanner.res.catalog_filter_remove
import com.tripplanner.res.catalog_nothing_found
import com.tripplanner.res.catalog_nothing_found_hint
import com.tripplanner.res.catalog_saved_only
import com.tripplanner.res.catalog_search_hint
import com.tripplanner.res.catalog_slow
import com.tripplanner.res.tab_catalog
import com.tripplanner.ui.base.Page
import com.tripplanner.ui.base.PagedList
import com.tripplanner.ui.base.PagedLoader
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import com.tripplanner.ui.kit.ActionPair
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.IconButtonKind
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteBanner
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteChip
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteSheet
import com.tripplanner.ui.kit.RouteSnackbarHost
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.cityColors
import com.tripplanner.ui.kit.isHugeText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Чем каталог ограничен по городам. */
sealed interface CatalogCities {
    /** Весь каталог, выбора города нет. */
    data object None : CatalogCities

    /** Место для дня поездки: сначала город этого дня, выбрать можно другой её город. */
    data class OfTrip(val tripId: String, val dayIndex: Int) : CatalogCities

    /** Города действующих поездок либо весь каталог; сначала — город ближайшей предстоящей поездки. */
    data object OfUser : CatalogCities
}

/**
 * @property categories null — справочник ещё не получен
 * @property interests интересы пользователя; пусто — отбирать по ним нечего
 * @property byInterests отмечено «По моим интересам»
 * @property cities города, между которыми можно выбирать
 * @property city город, местами которого ограничена выдача; null — весь каталог
 * @property area загрузка мест этого города сервером
 * @property savedOnly связи нет: показаны места города, сохранённые на устройстве
 */
data class CatalogState(
    val query: String = "",
    val selected: Set<String> = emptySet(),
    val categories: List<Category>? = null,
    val categoriesLoading: Boolean = true,
    val interests: Set<String> = emptySet(),
    val byInterests: Boolean = false,
    val cities: List<Destination> = emptyList(),
    val city: Destination? = null,
    val area: AreaLoad? = null,
    val savedOnly: Boolean = false,
    val places: PagedList<Place> = PagedList(),
    val message: UiText? = null,
) {
    /** Категории, которые уходят в запрос. */
    val activeCategories: Set<String> get() = if (byInterests) selected + interests else selected

    /** Есть ли у поиска условия: от этого зависит, как объяснять пустую выдачу. */
    val hasFilters: Boolean get() = query.isNotBlank() || activeCategories.isNotEmpty()

    /** Сервер ещё собирает места города. */
    val collecting: Boolean get() = area?.area != null && area.running

    fun category(slug: String): Category? = categories?.firstOrNull { it.slug == slug }

    fun categoryName(slug: String): String? = category(slug)?.name
}

/**
 * Каталог: поиск, фильтр по категориям, постраничная подгрузка. Используется на вкладке
 * «Каталог», при выборе места для поездки и — в режиме [manage] — у модератора.
 *
 * @param areas нужен, когда выдача ограничена городом: места нового города собирает сервер
 */
class CatalogViewModel(
    private val catalog: CatalogRepository,
    private val trips: TripRepository,
    private val manage: Boolean = false,
    areas: AreaRepository? = null,
    interests: Flow<List<String>> = flowOf(emptyList()),
    scope: CatalogCities = CatalogCities.None,
    today: LocalDate = today(),
) : StateViewModel<CatalogState>(CatalogState()) {
    /** Города поездок, которые закончились раньше этого дня, не показываются. */
    private val today = MutableStateFlow(today)

    private val loader = PagedLoader(
        scope = viewModelScope,
        pageSize = PAGE_SIZE,
        fetch = ::fetch,
        key = { it.id },
        read = { current.places },
        publish = { list -> update { it.copy(places = list) } },
        onPageError = ::showError,
    )

    private val watcher = areas?.let { AreaWatcher(viewModelScope, it, ::areaChanged) }

    /** Что выбрал сам пользователь; null — ещё ничего, действует город по умолчанию. */
    private var chosen: CityChoice? = null

    /** Места города ещё не были готовы: когда появятся, список нужно перечитать. */
    private var reloadWhenReady = false

    init {
        loadCategories()
        when (scope) {
            CatalogCities.None -> loader.reload()
            // До ответа базы город неизвестен, и показывать весь каталог рано.
            is CatalogCities.OfTrip -> watchCities(trips.observeTrip(scope.tripId).map { tripCities(it, scope.dayIndex) })
            CatalogCities.OfUser -> watchCities(
                combine(trips.observeTrips(), this.today) { list, day -> userCities(list.map { it.trip }, day) },
            )
        }
        viewModelScope.launch { interests.collect { list -> filter { it.copy(interests = list.toSet()) } } }
        // Каталог правили (место или категорию) либо сменили сервер — показанное устарело.
        viewModelScope.launch {
            catalog.version.drop(1).collect {
                loadCategories()
                current.city?.let { watcher?.restart(it) }
                loader.reload()
            }
        }
    }

    private suspend fun fetch(offset: Int, limit: Int): Page<Place> {
        val state = current
        if (offset == 0) update { it.copy(savedOnly = false) }
        val city = state.searchCity
        if (city != null) {
            val found = catalog.searchCity(city, state.query, state.activeCategories, limit, offset)
            if (found.saved) update { it.copy(savedOnly = true) }
            return Page(found.items, hasMore = !found.saved && offset + found.items.size < found.total)
        }
        val page = if (manage) {
            // Выдача модератора — вместе со скрытыми местами.
            catalog.managedSearch(state.query, state.activeCategories, limit, offset)
        } else {
            catalog.search(state.query, state.activeCategories, city = null, limit = limit, offset = offset)
        }
        return Page(page.items, hasMore = offset + page.items.size < page.total)
    }

    // --- Город ---

    private fun watchCities(cities: Flow<CityOptions>) {
        viewModelScope.launch {
            var known = false
            cities.distinctUntilChanged().collect { options ->
                update { it.copy(cities = options.cities) }
                val choice = chosen
                val city = when {
                    choice == null -> options.default
                    choice.city == null -> null
                    // Выбранный город могли убрать из поездки.
                    else -> options.cities.firstOrNull { it.key == choice.city.key } ?: options.default
                }
                if (!known || city != current.city) showCity(city)
                known = true
            }
        }
    }

    /** Ограничивает выдачу городом; null — весь каталог. */
    fun selectCity(city: Destination?) {
        chosen = CityChoice(city)
        if (city != current.city) showCity(city)
    }

    private fun showCity(city: Destination?) {
        if (city?.key != current.city?.key) {
            reloadWhenReady = false
            update { it.copy(area = null) }
        }
        update { it.copy(city = city) }
        watcher?.watch(listOfNotNull(city))
        loader.reload()
    }

    private fun areaChanged(key: String, load: AreaLoad) {
        val before = current
        if (before.city?.key != key) return
        update { it.copy(area = load) }
        if (!load.ready) {
            if (load.area != null || load.error != null) reloadWhenReady = true
            return
        }
        val widened = current.searchCity != before.searchCity
        if (reloadWhenReady || widened || before.savedOnly || before.places.error != null) {
            reloadWhenReady = false
            loader.reload()
        }
    }

    /** Просит сервер собрать места города ещё раз. */
    fun retryArea() {
        current.city?.let { watcher?.restart(it) }
    }

    /** Пока каталога нет на экране, о загрузке города сервер не спрашивают. */
    fun setVisible(visible: Boolean) {
        watcher?.setVisible(visible)
    }

    /** Экран снова виден: пока его не было, часть поездок могла закончиться. */
    fun setToday(today: LocalDate) {
        this.today.value = today
    }

    // --- Поиск и фильтры ---

    private fun loadCategories() {
        update { it.copy(categoriesLoading = it.categories == null) }
        // Без категорий каталог работает: строка фильтров просто не показывается.
        launch(onError = { update { it.copy(categoriesLoading = false) } }) {
            val loaded = catalog.categories()
            update { it.copy(categories = loaded, categoriesLoading = false) }
        }
    }

    fun onQueryChange(value: String) {
        update { it.copy(query = value) }
        loader.reload(debounce = true)
    }

    fun toggleCategory(slug: String) {
        filter { it.copy(selected = if (slug in it.selected) it.selected - slug else it.selected + slug) }
    }

    fun clearCategories() {
        filter { it.copy(selected = emptySet()) }
    }

    fun toggleInterests() {
        filter { it.copy(byInterests = !it.byInterests) }
    }

    /** Меняет отбор; выдача перечитывается, только если изменились категории запроса. */
    private fun filter(change: (CatalogState) -> CatalogState) {
        val before = current.activeCategories
        update(change)
        if (current.activeCategories != before) loader.reload()
    }

    fun loadMore() = loader.loadMore()

    /** Повторяет текущий поиск, а заодно загрузку категорий, если в прошлый раз она не удалась. */
    fun retry() {
        if (current.categories == null && !current.categoriesLoading) loadCategories()
        if (current.area?.let { !it.ready && !it.running } == true) retryArea()
        loader.reload()
    }

    /** Добавляет место в день поездки; используется в режиме выбора. */
    fun addToTrip(place: Place, tripId: String, dayIndex: Int) {
        launch(::showError) {
            trips.addPlace(tripId, place, dayIndex)
            update { it.copy(message = uiText(Res.string.catalog_added_to_trip, place.name)) }
        }
    }

    fun messageShown() = update { it.copy(message = null) }

    private fun showError(error: Throwable) = update { it.copy(message = error.toUiText()) }

    private companion object {
        const val PAGE_SIZE = 30
    }
}

/** Выбор пользователя: город либо весь каталог (null). */
private data class CityChoice(val city: Destination?)

/** @property default город, которым выдача ограничена, пока пользователь не выбрал сам */
internal data class CityOptions(val cities: List<Destination>, val default: Destination?)

/**
 * Круг, в котором ищутся места города. Не найдя мест рядом, сервер берёт круг шире, а поездку
 * могли сохранить раньше, чем он это выяснил.
 */
private val CatalogState.searchCity: Destination?
    get() {
        val loaded = area?.area?.takeIf { it.status == AreaStatus.Ready } ?: return city
        return city?.let { it.copy(radiusKm = maxOf(it.radiusKm, loaded.radiusKm)) }
    }

internal fun TripDestination.toDestination() = Destination(
    id = destinationId?.toInt(),
    name = name,
    region = region,
    countryCode = countryCode,
    country = country,
    lat = lat,
    lon = lon,
    radiusKm = radiusKm,
)

private fun Trip.cityOfDay(day: Int): Destination? =
    citiesByDay(destinations.orEmpty(), tripDays(startDate, endDate).size)
        .let { it.getOrNull(day) ?: it.lastOrNull() }
        ?.toDestination()

private fun List<TripDestination>.distinctCities(): List<Destination> =
    map { it.toDestination() }.distinctBy { it.key }

internal fun tripCities(trip: Trip?, dayIndex: Int): CityOptions =
    CityOptions(trip?.destinations.orEmpty().distinctCities(), trip?.cityOfDay(dayIndex))

/** Города действующих поездок, от ближайшей. */
internal fun userCities(trips: List<Trip>, today: LocalDate): CityOptions {
    val upcoming = trips.filter { !it.destinations.isNullOrEmpty() && !it.isArchived(today) }.sortedBy { it.startDate }
    // Поездка уже идёт — нужен город сегодняшнего дня.
    val default = upcoming.firstOrNull()?.let { it.cityOfDay(maxOf(it.startDate.daysUntil(today), 0)) }
    return CityOptions(upcoming.flatMap { it.destinations.orEmpty() }.distinctCities(), default)
}

@Composable
internal fun catalogViewModel(
    key: String,
    manage: Boolean = false,
    scope: CatalogCities = CatalogCities.None,
): CatalogViewModel = viewModel(key = key) {
    with(AppGraph.instance) {
        // У модератора список рабочий: ни городов поездок, ни интересов в нём нет.
        CatalogViewModel(catalog, trips, manage, areas, if (manage) flowOf(emptyList()) else auth.interests, scope)
    }
}

@Composable
fun CatalogTab(
    onOpenPlace: (String) -> Unit,
    model: CatalogViewModel = catalogViewModel("catalog", scope = CatalogCities.OfUser),
) {
    CatalogScaffold(
        title = stringResource(Res.string.tab_catalog),
        model = model,
        onOpenPlace = onOpenPlace,
        placeAction = null,
        insideTab = true,
        allCities = true,
        colored = true,
    )
}

@Composable
fun PlacePickerScreen(
    tripId: String,
    dayIndex: Int,
    onBack: () -> Unit,
    onOpenPlace: (String) -> Unit,
    model: CatalogViewModel = catalogViewModel("picker", scope = CatalogCities.OfTrip(tripId, dayIndex)),
) {
    CatalogScaffold(
        title = stringResource(Res.string.catalog_pick_for_day, dayIndex + 1),
        model = model,
        onOpenPlace = onOpenPlace,
        onBack = onBack,
        placeAction = { place -> model.addToTrip(place, tripId, dayIndex) },
        colored = true,
    )
}

/**
 * @param onBack null — это раздел главного экрана, возвращаться некуда
 * @param actions дополнительные кнопки в шапке — например, «Новое место» у модератора
 * @param allCities можно ли снять ограничение по городу
 * @param colored шапка цветом выбранного города; в панели модератора она обычная
 */
@Composable
internal fun CatalogScaffold(
    title: String,
    model: CatalogViewModel,
    onOpenPlace: (String) -> Unit,
    placeAction: ((Place) -> Unit)?,
    onBack: (() -> Unit)? = null,
    insideTab: Boolean = false,
    allCities: Boolean = false,
    colored: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    var filtering by remember { mutableStateOf(false) }
    TodayEffect(model, model::setToday)
    LifecycleStartEffect(model) {
        model.setVisible(true)
        onStopOrDispose { model.setVisible(false) }
    }

    Scaffold(
        topBar = {
            RouteHeader(
                title = title,
                onBack = onBack,
                sign = if (colored) cityColors(state.city?.name) else null,
                // На вложенном экране заголовок длинный, а флаг и так стоит у выбранного города.
                flag = state.city?.countryCode.takeIf { onBack == null },
                actions = actions,
                below = {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SearchField(
                            value = state.query,
                            onValueChange = model::onQueryChange,
                            // Полная подсказка крупным шрифтом в строку не помещается.
                            placeholder = stringResource(
                                if (isHugeText) Res.string.catalog_search_hint_short else Res.string.catalog_search_hint,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        CategoryFilterButton(state.categories, state.selected, onSign = colored) { filtering = true }
                    }
                },
            )
        },
        snackbarHost = { RouteSnackbarHost(snackbar) },
        contentWindowInsets = if (insideTab) TabInsets else ScaffoldDefaults.contentWindowInsets,
    ) { padding ->
        PlaceGrid(state, model, onOpenPlace, placeAction, allCities, Modifier.fillMaxSize().padding(padding))
    }

    if (filtering) {
        CategoryFilterSheet(
            categories = state.categories.orEmpty(),
            selected = state.selected,
            byInterests = state.byInterests && state.interests.isNotEmpty(),
            onToggle = model::toggleCategory,
            onClear = model::clearCategories,
            onDismiss = { filtering = false },
        )
    }
}

/**
 * Кнопка фильтра с числом выбранных категорий. Без справочника категорий фильтровать не по чему —
 * кнопки нет.
 *
 * @param onSign кнопка лежит на цветной шапке, а не на фоне экрана
 */
@Composable
internal fun CategoryFilterButton(
    categories: List<Category>?,
    selected: Set<String>,
    onSign: Boolean,
    onClick: () -> Unit,
) {
    if (categories.isNullOrEmpty()) return
    val soft = LocalRouteColors.current.soft
    RouteIconButton(
        icon = RouteIcons.Filter,
        label = if (selected.isEmpty()) {
            stringResource(Res.string.catalog_filter)
        } else {
            stringResource(Res.string.catalog_filter_count, selected.size)
        },
        onClick = onClick,
        modifier = if (onSign) Modifier else Modifier.background(soft, RouteShapes.Control),
        kind = if (onSign) IconButtonKind.Surface else IconButtonKind.Plain,
        badge = selected.size.takeIf { it > 0 },
    )
}

/**
 * Отметка «По моим интересам» и выбранные категории: по нажатию фильтр снимается. Нет ни
 * интересов, ни выбранных категорий — нет и строки.
 *
 * @param byInterests null — интересов у пользователя нет
 */
@Composable
internal fun CategoryFilterRow(
    categories: List<Category>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    byInterests: Boolean?,
    onToggleInterests: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chosen = categories.filter { it.slug in selected }
    if (chosen.isEmpty() && byInterests == null) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        if (byInterests != null) {
            item(key = "interests") {
                RouteChip(
                    stringResource(Res.string.catalog_by_interests),
                    selected = byInterests,
                    onClick = onToggleInterests,
                    icon = RouteIcons.Heart,
                )
            }
        }
        items(chosen, key = { it.slug }) { category ->
            val remove = stringResource(Res.string.catalog_filter_remove, category.name)
            RouteChip(
                category.name,
                selected = true,
                onClick = { onToggle(category.slug) },
                modifier = Modifier.semantics { contentDescription = remove },
                role = Role.Button,
                trailing = RouteIcons.Close,
            )
        }
        if (chosen.size > 1) {
            item(key = "reset") { RouteTextButton(stringResource(Res.string.action_reset), onClear) }
        }
    }
}

/**
 * Окно выбора категорий. Категории видны все сразу и разложены по группам: чтобы найти
 * нужную, достаточно взглянуть на три подписи, а не пролистывать строку из тринадцати.
 * Выдача под окном обновляется по мере выбора. Тот же выбор — на вкладке карты.
 *
 * @param byInterests выдача уже отобрана по интересам: выбранное здесь к ним добавляется
 */
@Composable
internal fun CategoryFilterSheet(
    categories: List<Category>,
    selected: Set<String>,
    byInterests: Boolean,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    RouteSheet(
        title = stringResource(Res.string.catalog_categories),
        onDismiss = onDismiss,
        footer = {
            ActionPair {
                RouteButton(
                    stringResource(Res.string.action_reset),
                    onClear,
                    kind = ButtonKind.Second,
                    enabled = selected.isNotEmpty(),
                )
                RouteButton(stringResource(Res.string.action_done), onDismiss)
            }
        },
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (byInterests) Hint(stringResource(Res.string.catalog_by_interests_hint))
            CategoryGroupChips(categories, selected, onToggle)
        }
    }
}

@Composable
private fun PlaceGrid(
    state: CatalogState,
    model: CatalogViewModel,
    onOpenPlace: (String) -> Unit,
    placeAction: ((Place) -> Unit)?,
    allCities: Boolean,
    modifier: Modifier,
) {
    val places = state.places
    val grid = rememberLazyGridState()
    // Новая выдача начинается сверху, а при возврате с карточки места положение остаётся прежним.
    var shownAttempt by rememberSaveable { mutableIntStateOf(places.attempt) }
    LaunchedEffect(places.attempt) {
        if (shownAttempt != places.attempt) grid.scrollToItem(0)
        shownAttempt = places.attempt
    }
    BoxWithConstraints(modifier) {
        val width = maxWidth - ScreenPadding * 2
        val columns = placeColumns(width)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = grid,
            contentPadding = PaddingValues(horizontal = ScreenPadding),
            horizontalArrangement = Arrangement.spacedBy(PlaceCardGap),
            modifier = Modifier.fillMaxSize(),
        ) {
            // Города и фильтры прокручиваются вместе с карточками: на повёрнутом экране и при
            // крупном шрифте закреплённые строки не оставили бы карточкам места.
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) { CatalogHeader(state, model, allCities) }
            itemsIndexed(places.items, key = { _, place -> place.id }) { index, place ->
                // Подгрузка следующей страницы, когда список докручен почти до конца.
                if (index >= places.items.size - 5) {
                    LaunchedEffect(places.items.size) { model.loadMore() }
                }
                val row = index - index % columns
                PlaceCard(
                    place = place,
                    category = state.category(place.category),
                    colors = cityColors(state.city?.name ?: place.cityName(state.cities)),
                    // Город уже выбран над списком, а в `city` у места бывает его район или пригород.
                    showCity = state.city == null,
                    query = state.query,
                    nameLines = rowNameLines(
                        places.items.subList(row, minOf(row + columns, places.items.size)).map { it.name },
                        width = placeCardWidth(width, columns),
                    ),
                    onClick = { onOpenPlace(place.id) },
                    onAdd = placeAction?.let { action -> { action(place) } },
                )
            }
            when {
                // Показывать нечего: выдача загружается, не загрузилась или пуста.
                places.items.isEmpty() -> item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    if (state.collecting && places.error == null && !state.hasFilters) {
                        // Город собирается минутами, и об этом уже сказано над карточками.
                        Skeleton { PlaceCardsSkeleton(columns) }
                    } else {
                        // У сообщения о проблеме свои поля, у карточек — поля сетки.
                        SkeletonOrProblem(
                            problem = catalogProblem(state, model::retry),
                            modifier = Modifier.fullWidth(),
                            resetKey = places.attempt,
                        ) {
                            Box(Modifier.padding(horizontal = ScreenPadding)) { PlaceCardsSkeleton(columns) }
                        }
                    }
                }
                // Подгружается следующая страница.
                places.loading -> items(columns) { Skeleton { PlaceCardSkeleton() } }
            }
        }
    }
}

/**
 * Над карточками: города, фильтры и то, что происходит с местами города. Промежутков между рядами нет:
 * область нажатия фильтра и так выше его самого.
 */
@Composable
private fun CatalogHeader(state: CatalogState, model: CatalogViewModel, allCities: Boolean) {
    Column(Modifier.padding(vertical = 4.dp)) {
        // Единственный город поездки выбирать не из чего.
        if (state.cities.size > 1 || allCities && state.cities.isNotEmpty()) {
            CityRow(state.cities, state.city, allCities, model::selectCity, Modifier.fullWidth())
        }
        CategoryFilterRow(
            categories = state.categories.orEmpty(),
            selected = state.selected,
            onToggle = model::toggleCategory,
            onClear = model::clearCategories,
            byInterests = state.byInterests.takeIf { state.interests.isNotEmpty() },
            onToggleInterests = model::toggleInterests,
            modifier = Modifier.fullWidth(),
        )
        CityNotice(state, model::retryArea)
    }
}

/** Строка, которая прокручивается вбок, идёт от края до края экрана, мимо полей сетки. */
private fun Modifier.fullWidth(): Modifier = layout { measurable, constraints ->
    val margin = ScreenPadding.roundToPx()
    val row = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth + margin * 2))
    layout(constraints.maxWidth, row.height) { row.place(-margin, 0) }
}

/** Выбор города; [all] — первым стоит «Все». */
@Composable
private fun CityRow(
    cities: List<Destination>,
    selected: Destination?,
    all: Boolean,
    onSelect: (Destination?) -> Unit,
    modifier: Modifier,
) {
    val options = if (all) listOf(null) + cities else cities
    val index = options.indexOfFirst { it?.key == selected?.key }.coerceAtLeast(0)
    val row = rememberLazyListState()
    // Городов бывает до двадцати: выбранный должен быть виден.
    LaunchedEffect(index) {
        if (row.layoutInfo.visibleItemsInfo.none { it.index == index }) row.scrollToItem(index)
    }
    LazyRow(
        state = row,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.selectableGroup(),
    ) {
        itemsIndexed(options, key = { _, city -> city?.key ?: "all" }) { position, city ->
            RouteChip(
                city?.name ?: stringResource(Res.string.catalog_all_cities),
                selected = position == index,
                onClick = { onSelect(city) },
                role = Role.RadioButton,
                flag = city?.countryCode,
            )
        }
    }
}

/** Сервер собирает места города, не смог их собрать или связи с ним нет. */
@Composable
private fun CityNotice(state: CatalogState, onRetry: () -> Unit) {
    val city = state.city ?: return
    val load = state.area
    when {
        state.savedOnly -> Notice(stringResource(Res.string.catalog_saved_only), RouteIcons.Offline)
        state.collecting -> Notice(
            stringResource(Res.string.catalog_city_loading, city.name) + "\n" +
                stringResource(load?.area.stage()) + ". " + stringResource(Res.string.catalog_city_loading_hint),
            RouteIcons.Hourglass,
        )
        // Без связи об этом скажет сама выдача: она либо не загрузилась, либо сохранённая.
        load == null || load.ready || load.running || load.offline -> Unit
        else -> Notice(
            listOfNotNull(
                stringResource(
                    if (state.places.items.isEmpty()) Res.string.catalog_city_failed else Res.string.catalog_city_failed_partly,
                    city.name,
                ),
                load.error?.resolve(),
            ).joinToString("\n"),
            RouteIcons.Warning,
            stringResource(Res.string.action_retry) to onRetry,
        )
    }
}

private fun Area?.stage(): StringResource = when (this?.stage) {
    "places" -> Res.string.area_stage_places
    "details" -> Res.string.area_stage_details
    "saving" -> Res.string.area_stage_saving
    else -> Res.string.area_queue
}

/** Плашка над карточками; об изменениях в ней сообщает экранный диктор. */
@Composable
private fun Notice(text: String, icon: ImageVector, action: Pair<String, () -> Unit>? = null) {
    RouteBanner(
        text,
        icon,
        Modifier.padding(top = 4.dp, bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        action = action,
    )
}

@Composable
private fun catalogProblem(state: CatalogState, onRetry: () -> Unit): Problem = when {
    state.places.loading || state.places.error != null ->
        loadProblem(state.places.error, Res.string.catalog_slow, Res.string.catalog_failed, onRetry)
    state.hasFilters -> Problem(
        stringResource(Res.string.catalog_nothing_found),
        stringResource(Res.string.catalog_nothing_found_hint),
    )
    state.city != null -> Problem(stringResource(Res.string.catalog_city_empty))
    else -> Problem(stringResource(Res.string.catalog_empty))
}
