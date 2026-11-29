package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.userMessage
import com.tripplanner.model.Category
import com.tripplanner.model.Place
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Состояние каталога: поиск, фильтр по категориям, постраничная подгрузка.
 * Используется и на вкладке «Каталог», и при выборе места для поездки.
 */
class CatalogViewModel(private val manage: Boolean = false) : ViewModel() {
    private val graph = AppGraph.instance
    private var searchJob: Job? = null

    var query by mutableStateOf("")
        private set
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set
    var categories by mutableStateOf<List<Category>>(emptyList())
        private set

    /** true, пока справочник категорий запрашивается. */
    var categoriesLoading by mutableStateOf(true)
        private set
    var places by mutableStateOf<List<Place>>(emptyList())
        private set
    var total by mutableStateOf(0)
        private set
    var loading by mutableStateOf(true)
        private set

    /** Текст ошибки, если первую страницу выдачи получить не удалось. */
    var loadError by mutableStateOf<String?>(null)
        private set

    /** Номер поискового запроса: с каждым новым скелетон и его таймер начинаются заново. */
    var attempt by mutableStateOf(0)
        private set
    var message by mutableStateOf<String?>(null)
    var showMap by mutableStateOf(false)

    val canLoadMore: Boolean get() = !loading && places.size < total

    init {
        loadCategories()
        reload(debounce = false)
        // Каталог правили (место или категорию) — показанное устарело.
        viewModelScope.launch {
            graph.catalog.version.drop(1).collect {
                loadCategories()
                reload(debounce = false)
            }
        }
    }

    private fun loadCategories() {
        categoriesLoading = categories.isEmpty()
        viewModelScope.launch {
            runCatching { graph.catalog.categories() }.onSuccess { categories = it }
            categoriesLoading = false
        }
    }

    fun categoryName(slug: String): String? = categories.firstOrNull { it.slug == slug }?.name

    fun onQueryChange(value: String) {
        query = value
        reload(debounce = true)
    }

    fun toggleCategory(slug: String) {
        selected = if (slug in selected) selected - slug else selected + slug
        reload(debounce = false)
    }

    fun loadMore() {
        if (!canLoadMore) return
        load(offset = places.size, debounce = false)
    }

    /** Добавляет место в день поездки; используется в режиме выбора. */
    fun addToTrip(place: Place, tripId: String, dayIndex: Int) {
        viewModelScope.launch {
            graph.trips.addPlace(tripId, place, dayIndex)
            message = "«${place.name}» добавлено в поездку"
        }
    }

    /** Повторяет текущий поиск, а заодно загрузку категорий, если в прошлый раз она не удалась. */
    fun retry() {
        if (categories.isEmpty() && !categoriesLoading) loadCategories()
        reload(debounce = false)
    }

    /** Есть ли у поиска условия: от этого зависит, как объяснять пустую выдачу. */
    val hasFilters: Boolean get() = query.isNotBlank() || selected.isNotEmpty()

    private fun reload(debounce: Boolean) = load(offset = 0, debounce = debounce)

    private fun load(offset: Int, debounce: Boolean) {
        // Новый запрос отменяет предыдущий: важен только ответ на последний ввод.
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            // Пауза, чтобы не дёргать сервер на каждую набранную букву.
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            loading = true
            // Новый поиск: прежняя выдача убирается, на её месте до ответа — скелетон.
            // При подгрузке следующей страницы уже показанное остаётся.
            if (offset == 0) {
                places = emptyList()
                total = 0
                loadError = null
                attempt++
            }
            try {
                val page = if (manage) {
                    graph.catalog.managedSearch(query, selected, limit = PAGE_SIZE, offset = offset)
                } else {
                    graph.catalog.search(query, selected, city = null, limit = PAGE_SIZE, offset = offset)
                }
                places = if (offset == 0) page.items else places + page.items
                total = page.total
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // Сбой первой страницы объясняет экран проблемы на месте списка;
                // сбой подгрузки — всплывающая плашка, уже показанное остаётся.
                if (offset == 0) loadError = e.userMessage() else message = e.userMessage()
            } finally {
                loading = false
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 30
        const val SEARCH_DEBOUNCE_MS = 400L
    }
}

@Composable
fun CatalogTab(onOpenPlace: (String) -> Unit, model: CatalogViewModel = viewModel { CatalogViewModel() }) {
    CatalogScaffold(
        title = "Каталог",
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
    model: CatalogViewModel = viewModel { CatalogViewModel() },
) {
    CatalogScaffold(
        title = "Добавить место · день ${dayIndex + 1}",
        model = model,
        onOpenPlace = onOpenPlace,
        navigationIcon = { BackButton(onBack) },
        placeAction = { place -> model.addToTrip(place, tripId, dayIndex) },
    )
}

/**
 * @param actions дополнительные кнопки в шапке
 * @param floatingActionButton кнопка поверх списка — например, «Добавить место» у модератора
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
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(model.message, snackbar) { model.message = null }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = navigationIcon,
                actions = {
                    IconButton(onClick = { model.showMap = !model.showMap }) {
                        if (model.showMap) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Показать списком")
                        } else {
                            Icon(Icons.Default.LocationOn, contentDescription = "Показать на карте")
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
                value = model.query,
                onValueChange = model::onQueryChange,
                placeholder = { Text("Название или описание") },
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
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            if (model.categories.isEmpty()) {
                // Пока категории загружаются — заготовки; если получить их не удалось,
                // строка фильтров не показывается (о сбое скажет список ниже).
                if (model.categoriesLoading) {
                    // Отступы подобраны так, чтобы заготовки стояли там же, где появятся категории.
                    Skeleton(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (width in listOf(180.dp, 80.dp, 140.dp)) {
                                Bone(Modifier.width(width).height(32.dp), RoundedCornerShape(8.dp))
                            }
                        }
                    }
                }
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    items(model.categories, key = { it.slug }) { category ->
                        FilterChip(
                            selected = category.slug in model.selected,
                            onClick = { model.toggleCategory(category.slug) },
                            label = { Text(category.name) },
                        )
                    }
                }
            }

            if (model.showMap) {
                PlannerMap(
                    markers = model.places.map { MapMarker(it.id, it.lat, it.lon) },
                    modifier = Modifier.fillMaxSize(),
                    onMarkerClick = onOpenPlace,
                )
            } else {
                PlaceList(model, onOpenPlace, placeAction)
            }
        }
    }
}

@Composable
private fun PlaceList(model: CatalogViewModel, onOpenPlace: (String) -> Unit, placeAction: ((Place) -> Unit)?) {
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(model.places, key = { _, place -> place.id }) { index, place ->
            // Подгрузка следующей страницы, когда список докручен почти до конца.
            if (index >= model.places.size - 5) {
                LaunchedEffect(model.places.size) { model.loadMore() }
            }
            PlaceRow(
                place = place,
                categoryName = model.categoryName(place.category),
                onClick = { onOpenPlace(place.id) },
                onAdd = placeAction?.let { action -> { action(place) } },
            )
            HorizontalDivider()
        }
        when {
            // Показывать нечего: выдача загружается, не загрузилась или пуста.
            model.places.isEmpty() -> item(key = "empty") {
                SkeletonOrProblem(problem = catalogProblem(model), resetKey = model.attempt) {
                    Column {
                        repeat(INITIAL_SKELETONS) {
                            PlaceRowSkeleton()
                            HorizontalDivider()
                        }
                    }
                }
            }
            // Подгружается следующая страница.
            model.loading -> items(MORE_SKELETONS) {
                Skeleton { PlaceRowSkeleton() }
                HorizontalDivider()
            }
        }
    }
}

private fun catalogProblem(model: CatalogViewModel): Problem {
    val error = model.loadError
    return when {
        model.loading -> slowLoadingProblem("Каталог загружается слишком долго", model::retry)
        error != null -> Problem("Не удалось загрузить каталог", error, "Повторить" to model::retry)
        model.hasFilters -> Problem("Ничего не найдено", "Измените запрос или снимите фильтры")
        else -> Problem("В каталоге пока нет мест")
    }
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
                url = thumbnailUrl(url),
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
            val hidden = if (place.isPublished) null else "Скрыто"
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
                Icon(Icons.Default.Add, contentDescription = "Добавить в поездку")
            }
        }
    }
}
