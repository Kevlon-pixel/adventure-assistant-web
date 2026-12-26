package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Destination
import com.tripplanner.res.Res
import com.tripplanner.res.action_close
import com.tripplanner.res.action_retry
import com.tripplanner.res.where_add
import com.tripplanner.res.where_added
import com.tripplanner.res.where_city_down
import com.tripplanner.res.where_city_remove
import com.tripplanner.res.where_city_up
import com.tripplanner.res.where_full
import com.tripplanner.res.where_hint
import com.tripplanner.res.where_map_failed
import com.tripplanner.res.where_more
import com.tripplanner.res.where_nearest
import com.tripplanner.res.where_nearest_to
import com.tripplanner.res.where_nothing
import com.tripplanner.res.where_nothing_hint
import com.tripplanner.res.where_pick_failed
import com.tripplanner.res.where_search
import com.tripplanner.res.where_search_failed
import com.tripplanner.res.where_searching
import com.tripplanner.res.where_skip
import com.tripplanner.res.where_skip_hint
import com.tripplanner.res.where_source
import com.tripplanner.res.where_title
import com.tripplanner.res.where_unnamed
import com.tripplanner.res.where_unnamed_hint
import com.tripplanner.res.where_unnamed_name
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import org.jetbrains.compose.resources.stringResource

/** Ширина боковой панели, когда экран повёрнут: карта занимает остальное. */
internal val WIZARD_SIDE_WIDTH = 380.dp
private val SheetRadius = 28.dp

/** Список городов не должен закрывать карту: дальше он прокручивается. */
private val CITIES_MAX_HEIGHT = 208.dp

/**
 * Шаг «Куда?»: карта мира, поверх неё — поиск, внизу — предложенный город либо уже выбранные.
 * На повёрнутом экране всё это стоит сбоку от карты: иначе на неё не осталось бы высоты.
 */
@Composable
internal fun WhereStep(state: TripWizardState, model: TripWizardViewModel) {
    val density = LocalDensity.current
    var topHeight by remember { mutableIntStateOf(0) }
    var bottomHeight by remember { mutableIntStateOf(0) }
    val suggesting = state.query.isNotBlank()

    @Composable
    fun map(insets: PaddingValues, modifier: Modifier) {
        val focusManager = LocalFocusManager.current
        // Сам движок неудавшуюся карту не перезагружает: повтор создаёт её заново.
        key(state.mapAttempt) {
            CityPickerMap(
                cities = state.cities,
                pick = state.pick?.point,
                camera = model.camera,
                focus = state.focus,
                insets = insets,
                onFocusShown = model::focusShown,
                onLoad = model::mapLoaded,
                onMove = model::cameraMoved,
                onTap = { point, label ->
                    focusManager.clearFocus()
                    model.pick(point, label)
                },
                modifier = modifier,
            )
        }
    }

    @Composable
    fun top(header: Boolean = true) {
        if (header) WizardHeader(state, stringResource(Res.string.where_title), model::back)
        SearchField(
            value = state.query,
            onValueChange = model::search,
            placeholder = stringResource(Res.string.where_search),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (header) 16.dp else 4.dp).heightIn(min = 52.dp),
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            Row {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
                    Column(
                        Modifier.width(WIZARD_SIDE_WIDTH).fillMaxHeight()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
                            ),
                    ) {
                        // С открытой клавиатурой высоты едва хватает на сами подсказки.
                        top(header = !suggesting)
                        if (suggesting) {
                            Suggestions(state, model)
                        } else {
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                                WherePanel(state, model, scrolls = false)
                            }
                            if (state.pick == null && state.cities.isNotEmpty()) {
                                WizardNextButton(state, model::next, Modifier.padding(16.dp))
                            }
                        }
                    }
                }
                map(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)
                        .exclude(WindowInsets.ime).asPaddingValues(),
                    Modifier.weight(1f),
                )
            }
        } else {
            with(density) {
                map(PaddingValues(top = topHeight.toDp(), bottom = bottomHeight.toDp()), Modifier.fillMaxSize())
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(bottomStart = SheetRadius, bottomEnd = SheetRadius),
                shadowElevation = 6.dp,
                // Отступ клавиатуры снаружи: он ограничивает список подсказок, а не растягивает плашку.
                modifier = Modifier.align(Alignment.TopCenter).imePadding(),
            ) {
                Column(Modifier.statusBarsPadding()) {
                    // Подсказки в высоту не входят: карта под ними двигаться не должна.
                    Column(Modifier.onSizeChanged { topHeight = it.height }) { top() }
                    if (suggesting) Suggestions(state, model)
                }
            }
            if (!suggesting) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(topStart = SheetRadius, topEnd = SheetRadius),
                    shadowElevation = 12.dp,
                    modifier = Modifier.align(Alignment.BottomCenter).imePadding()
                        .onSizeChanged { bottomHeight = it.height },
                ) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                        WherePanel(state, model, scrolls = true)
                        if (state.pick == null && state.cities.isNotEmpty()) {
                            WizardNextButton(state, model::next, Modifier.padding(top = 12.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Подсказки поиска либо объяснение, почему их нет. */
@Composable
private fun Suggestions(state: TripWizardState, model: TripWizardViewModel) {
    val focusManager = LocalFocusManager.current
    val results = state.results
    val error = state.searchError
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).verticalScroll(rememberScrollState())) {
        when {
            error != null -> Column(Modifier.padding(horizontal = 16.dp)) {
                Failure(stringResource(Res.string.where_search_failed), error, model::retrySearch)
                SkipCities(state, model)
            }
            results == null -> Searching(Modifier.padding(horizontal = 16.dp))
            results.isEmpty() -> Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(Res.string.where_nothing), style = MaterialTheme.typography.titleMedium)
                Hint(stringResource(Res.string.where_nothing_hint))
            }
            else -> {
                for (city in results) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                focusManager.clearFocus()
                                model.pick(city)
                            }
                            .heightIn(min = 60.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconBadge(Icons.Default.LocationOn)
                        CityText(city, Modifier.weight(1f))
                    }
                }
                Text(
                    stringResource(Res.string.where_source),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                )
            }
        }
    }
}

/** Нижняя часть шага: предложенный город, а без него — выбранные города или подсказка. */
@Composable
private fun ColumnScope.WherePanel(state: TripWizardState, model: TripWizardViewModel, scrolls: Boolean) {
    val pick = state.pick
    when {
        pick != null -> PickCard(state, pick, model)
        // О незагрузившейся карте сказано ниже: просить нажать на неё незачем.
        state.cities.isEmpty() -> if (!state.mapFailed) Hint(stringResource(Res.string.where_hint))
        else -> {
            ChosenCities(state.cities, model, scrolls)
            // Когда городов уже несколько, пользователь и так знает, что их можно добавлять.
            if (state.cities.size == 1) Hint(stringResource(Res.string.where_more))
        }
    }
    if (pick == null && state.mapFailed) {
        MapFailure(stringResource(Res.string.where_map_failed), model::retryMap)
    }
    SkipCities(state, model)
}

@Composable
private fun PickCard(state: TripWizardState, pick: CityPick, model: TripWizardViewModel) {
    Row(verticalAlignment = Alignment.Top) {
        // Экранный диктор сам прочтёт, что нашлось: взгляд и палец в это время на карте.
        Box(Modifier.weight(1f).padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            when (pick) {
                is CityPick.Loading -> Searching()
                is CityPick.Found -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    pick.nearestTo?.let { near ->
                        Text(
                            if (near.isEmpty()) {
                                stringResource(Res.string.where_nearest)
                            } else {
                                stringResource(Res.string.where_nearest_to, near)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(pick.city.name, style = MaterialTheme.typography.headlineSmall)
                    pick.city.placeLine()?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    pick.city.population?.let { Hint(residentsCount(it)) }
                }
                is CityPick.Unnamed -> Column {
                    Text(stringResource(Res.string.where_unnamed), style = MaterialTheme.typography.titleLarge)
                    Hint(stringResource(Res.string.where_unnamed_hint))
                }
                is CityPick.Failed ->
                    Failure(stringResource(Res.string.where_pick_failed), pick.error, model::retryPick)
            }
        }
        IconButton(onClick = model::dismissPick) {
            Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.action_close))
        }
    }
    when (pick) {
        is CityPick.Found -> if (state.contains(pick.city)) {
            Row(
                Modifier.padding(top = 12.dp).heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(Res.string.where_added), style = MaterialTheme.typography.titleMedium)
            }
        } else if (state.citiesFull) {
            Hint(stringResource(Res.string.where_full, MAX_TRIP_CITIES))
        } else {
            AddButton(enabled = true, onClick = model::addPicked)
        }
        is CityPick.Unnamed -> {
            OutlinedTextField(
                value = pick.name,
                onValueChange = model::namePoint,
                label = { Text(stringResource(Res.string.where_unnamed_name)) },
                isError = pick.error != null,
                supportingText = pick.error?.let { error -> { Text(error.resolve()) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            AddButton(enabled = pick.canAdd, onClick = model::addPicked)
        }
        is CityPick.Loading, is CityPick.Failed -> Unit
    }
}

@Composable
private fun AddButton(enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp),
    ) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(
            stringResource(Res.string.where_add),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** Города поездки по порядку; [scrolls] — список сам ограничивает свою высоту. */
@Composable
private fun ChosenCities(cities: List<Destination>, model: TripWizardViewModel, scrolls: Boolean) {
    if (!scrolls) {
        cities.forEachIndexed { index, city -> ChosenCity(index, city, cities.size, model) }
        return
    }
    val list = rememberLazyListState()
    // Добавленный город встаёт последним — его должно быть видно.
    LaunchedEffect(cities.size) { list.animateScrollToItem(cities.lastIndex) }
    LazyColumn(state = list, modifier = Modifier.heightIn(max = CITIES_MAX_HEIGHT)) {
        itemsIndexed(cities, key = { _, city -> city.key }) { index, city ->
            Box(Modifier.animateItem()) { ChosenCity(index, city, cities.size, model) }
        }
    }
}

@Composable
private fun ChosenCity(index: Int, city: Destination, total: Int, model: TripWizardViewModel) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CityNumber(index + 1)
        Spacer(Modifier.width(12.dp))
        CityText(city, Modifier.weight(1f))
        if (total > 1) {
            CityAction(Icons.Default.KeyboardArrowUp, stringResource(Res.string.where_city_up, city.name), index > 0) {
                model.moveCity(city.key, -1)
            }
            CityAction(
                Icons.Default.KeyboardArrowDown,
                stringResource(Res.string.where_city_down, city.name),
                index < total - 1,
            ) { model.moveCity(city.key, 1) }
        }
        CityAction(Icons.Default.Close, stringResource(Res.string.where_city_remove, city.name)) {
            model.removeCity(city.key)
        }
    }
}

@Composable
private fun CityAction(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(icon, contentDescription = label)
    }
}

/** Название города и, если они известны, регион и страна. */
@Composable
internal fun CityText(city: Destination, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            city.name,
            Modifier.keepWordsWhole(listOf(city.name), MaterialTheme.typography.titleMedium),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        city.placeLine()?.let {
            Text(
                it,
                Modifier.keepWordsWhole(listOf(it), MaterialTheme.typography.bodySmall),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** «Калининградская область, Россия». Регион, названный как сам город, не повторяется. */
internal fun Destination.placeLine(): String? =
    listOfNotNull(region?.takeIf { it != name }, country).joinToString(", ").ifEmpty { null }

@Composable
private fun Searching(modifier: Modifier = Modifier) {
    Row(
        modifier.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        Hint(stringResource(Res.string.where_searching))
    }
}

@Composable
private fun Failure(title: String, reason: UiText, onRetry: () -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Hint(reason.resolve())
        RetryButton(onRetry)
    }
}

@Composable
private fun RetryButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(vertical = 12.dp)) {
        Text(stringResource(Res.string.action_retry))
    }
}

/** Выход для тех, у кого нет связи: дальше можно идти и без города. */
@Composable
private fun SkipCities(state: TripWizardState, model: TripWizardViewModel) {
    if (!state.canSkipCities) return
    Column(Modifier.padding(top = 4.dp)) {
        Hint(stringResource(Res.string.where_skip_hint))
        Button(
            onClick = model::skipCities,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp),
        ) { Text(stringResource(Res.string.where_skip), style = MaterialTheme.typography.titleMedium) }
    }
}
