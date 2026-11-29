package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.TripRepository
import com.tripplanner.model.Category
import com.tripplanner.model.Place
import com.tripplanner.res.Res
import com.tripplanner.res.action_clear
import com.tripplanner.res.catalog_add_to_trip
import com.tripplanner.res.catalog_added_to_trip
import com.tripplanner.res.catalog_empty
import com.tripplanner.res.catalog_failed
import com.tripplanner.res.catalog_hidden
import com.tripplanner.res.catalog_nothing_found
import com.tripplanner.res.catalog_nothing_found_hint
import com.tripplanner.res.catalog_pick_title
import com.tripplanner.res.catalog_search_hint
import com.tripplanner.res.catalog_show_list
import com.tripplanner.res.catalog_show_map
import com.tripplanner.res.catalog_slow
import com.tripplanner.res.tab_catalog
import com.tripplanner.ui.base.Page
import com.tripplanner.ui.base.PagedList
import com.tripplanner.ui.base.PagedLoader
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * @property categories null — справочник ещё не получен
 */
data class CatalogState(
    val query: String = "",
    val selected: Set<String> = emptySet(),
    val categories: List<Category>? = null,
    val categoriesLoading: Boolean = true,
    val places: PagedList<Place> = PagedList(),
    val showMap: Boolean = false,
    val message: UiText? = null,
) {
    /** Есть ли у поиска условия: от этого зависит, как объяснять пустую выдачу. */
    val hasFilters: Boolean get() = query.isNotBlank() || selected.isNotEmpty()

    fun categoryName(slug: String): String? = categories?.firstOrNull { it.slug == slug }?.name
}

/**
 * Каталог: поиск, фильтр по категориям, постраничная подгрузка. Используется на вкладке
 * «Каталог», при выборе места для поездки и — в режиме [manage] — у модератора.
 */
class CatalogViewModel(
    private val catalog: CatalogRepository,
    private val trips: TripRepository,
    private val manage: Boolean = false,
) : StateViewModel<CatalogState>(CatalogState()) {

    private val loader = PagedLoader(
        scope = viewModelScope,
        pageSize = PAGE_SIZE,
        fetch = { offset, limit ->
            val state = current
            val page = if (manage) {
                // Выдача модератора — вместе со скрытыми местами.
                catalog.managedSearch(state.query, state.selected, limit, offset)
            } else {
                catalog.search(state.query, state.selected, city = null, limit = limit, offset = offset)
            }
            Page(page.items, hasMore = offset + page.items.size < page.total)
        },
        read = { current.places },
        publish = { list -> update { it.copy(places = list) } },
        onPageError = ::showError,
    )

    init {
        loadCategories()
        loader.reload()
        // Каталог правили (место или категорию) — показанное устарело.
        viewModelScope.launch {
            catalog.version.drop(1).collect {
                loadCategories()
                loader.reload()
            }
        }
    }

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
        update { it.copy(selected = if (slug in it.selected) it.selected - slug else it.selected + slug) }
        loader.reload()
    }

    fun loadMore() = loader.loadMore()

    fun toggleMap() = update { it.copy(showMap = !it.showMap) }

    /** Повторяет текущий поиск, а заодно загрузку категорий, если в прошлый раз она не удалась. */
    fun retry() {
        if (current.categories == null && !current.categoriesLoading) loadCategories()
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

@Composable
internal fun catalogViewModel(key: String, manage: Boolean = false): CatalogViewModel =
    viewModel(key = key) { with(AppGraph.instance) { CatalogViewModel(catalog, trips, manage) } }

@Composable
fun CatalogTab(onOpenPlace: (String) -> Unit, model: CatalogViewModel = catalogViewModel("catalog")) {
    CatalogScaffold(
        title = stringResource(Res.string.tab_catalog),
        model = model,
        onOpenPlace = onOpenPlace,
        navigationIcon = {},
        placeAction = null,
        insideTab = true,
    )
}

@Composable
fun PlacePickerScreen(
    tripId: String,
    dayIndex: Int,
    onBack: () -> Unit,
    onOpenPlace: (String) -> Unit,
    model: CatalogViewModel = catalogViewModel("picker"),
) {
    CatalogScaffold(
        title = stringResource(Res.string.catalog_pick_title, dayIndex + 1),
        model = model,
        onOpenPlace = onOpenPlace,
        navigationIcon = { BackButton(onBack) },
        placeAction = { place -> model.addToTrip(place, tripId, dayIndex) },
    )
}

/**
 * @param actions дополнительные кнопки в шапке
 * @param floatingActionButton кнопка поверх списка — например, «Новое место» у модератора
 */
@Composable
internal fun CatalogScaffold(
    title: String,
    model: CatalogViewModel,
    onOpenPlace: (String) -> Unit,
    navigationIcon: @Composable () -> Unit,
    placeAction: ((Place) -> Unit)?,
    insideTab: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = navigationIcon,
                actions = {
                    IconButton(onClick = model::toggleMap) {
                        if (state.showMap) {
                            Icon(Icons.AutoMirrored.Filled.List, stringResource(Res.string.catalog_show_list))
                        } else {
                            Icon(Icons.Default.LocationOn, stringResource(Res.string.catalog_show_map))
                        }
                    }
                    actions()
                },
            )
        },
        floatingActionButton = floatingActionButton,
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = if (insideTab) TabInsets else ScaffoldDefaults.contentWindowInsets,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = model::onQueryChange,
                placeholder = { Text(stringResource(Res.string.catalog_search_hint)) },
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
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            CategoryFilter(state, model::toggleCategory)

            if (state.showMap) {
                PlannerMap(
                    markers = state.places.items.map { MapMarker(it.id, it.lat, it.lon) },
                    modifier = Modifier.fillMaxSize(),
                    onMarkerClick = onOpenPlace,
                )
            } else {
                PlaceList(state, model, onOpenPlace, placeAction)
            }
        }
    }
}

@Composable
private fun CategoryFilter(state: CatalogState, onToggle: (String) -> Unit) {
    val categories = state.categories
    if (categories.isNullOrEmpty()) {
        // Пока категории загружаются — заготовки; если получить их не удалось,
        // строка фильтров не показывается (о сбое скажет список ниже).
        if (state.categoriesLoading) {
            // Отступы подобраны так, чтобы заготовки стояли там же, где появятся категории.
            Skeleton(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (width in listOf(180.dp, 80.dp, 140.dp)) {
                        Bone(Modifier.width(width).height(32.dp), RoundedCornerShape(8.dp))
                    }
                }
            }
        }
        return
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(vertical = 8.dp),
    ) {
        items(categories, key = { it.slug }) { category ->
            FilterChip(
                selected = category.slug in state.selected,
                onClick = { onToggle(category.slug) },
                label = { Text(category.name) },
            )
        }
    }
}

@Composable
private fun PlaceList(
    state: CatalogState,
    model: CatalogViewModel,
    onOpenPlace: (String) -> Unit,
    placeAction: ((Place) -> Unit)?,
) {
    val places = state.places
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(places.items, key = { _, place -> place.id }) { index, place ->
            // Подгрузка следующей страницы, когда список докручен почти до конца.
            if (index >= places.items.size - 5) {
                LaunchedEffect(places.items.size) { model.loadMore() }
            }
            PlaceRow(
                place = place,
                categoryName = state.categoryName(place.category),
                onClick = { onOpenPlace(place.id) },
                onAdd = placeAction?.let { action -> { action(place) } },
            )
            HorizontalDivider()
        }
        when {
            // Показывать нечего: выдача загружается, не загрузилась или пуста.
            places.items.isEmpty() -> item(key = "empty") {
                SkeletonOrProblem(problem = catalogProblem(state, model::retry), resetKey = places.attempt) {
                    Column {
                        repeat(INITIAL_SKELETONS) {
                            PlaceRowSkeleton()
                            HorizontalDivider()
                        }
                    }
                }
            }
            // Подгружается следующая страница.
            places.loading -> items(MORE_SKELETONS) {
                Skeleton { PlaceRowSkeleton() }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun catalogProblem(state: CatalogState, onRetry: () -> Unit): Problem = when {
    state.places.loading || state.places.error != null ->
        loadProblem(state.places.error, Res.string.catalog_slow, Res.string.catalog_failed, onRetry)
    state.hasFilters -> Problem(
        stringResource(Res.string.catalog_nothing_found),
        stringResource(Res.string.catalog_nothing_found_hint),
    )
    else -> Problem(stringResource(Res.string.catalog_empty))
}

private const val INITIAL_SKELETONS = 8
private const val MORE_SKELETONS = 2

@Composable
fun PlaceRow(place: Place, categoryName: String?, onClick: () -> Unit, onAdd: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        place.imageUrl?.let { url ->
            NetworkImage(
                url = LocalImageUrls.current.thumbnail(url),
                contentDescription = null,
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                place.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // «Скрыто» видит только модератор: обычная выдача таких мест не содержит.
            val hidden = if (place.isPublished) null else stringResource(Res.string.catalog_hidden)
            val details = listOfNotNull(hidden, categoryName, place.city).joinToString(" · ")
            if (details.isNotEmpty()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onAdd != null) {
            IconButton(onClick = onAdd) {
                Icon(Icons.Default.Add, contentDescription = stringResource(Res.string.catalog_add_to_trip))
            }
        }
    }
}
