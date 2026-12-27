package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Destination
import com.tripplanner.res.Res
import com.tripplanner.res.action_close
import com.tripplanner.res.action_retry
import com.tripplanner.res.where_add
import com.tripplanner.res.where_add_more
import com.tripplanner.res.where_added
import com.tripplanner.res.where_city_down
import com.tripplanner.res.where_city_remove
import com.tripplanner.res.where_city_up
import com.tripplanner.res.where_full
import com.tripplanner.res.where_hint
import com.tripplanner.res.where_map_failed
import com.tripplanner.res.where_nearest
import com.tripplanner.res.where_nearest_to
import com.tripplanner.res.where_nothing
import com.tripplanner.res.where_nothing_hint
import com.tripplanner.res.where_nothing_in_country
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
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.CountryFlag
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.NumberDisc
import com.tripplanner.ui.kit.OnSign
import com.tripplanner.ui.kit.PinnedBar
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteField
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteSearch
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteSpinner
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.bottomLine
import com.tripplanner.ui.kit.isHugeText
import org.jetbrains.compose.resources.stringResource

/** Ширина боковой панели, когда экран повёрнут: карта занимает остальное. */
internal val WIZARD_SIDE_WIDTH = 380.dp

/** Список городов не должен закрывать карту: дальше он прокручивается. На узком экране она и так мала. */
private val CITIES_MAX_HEIGHT = 176.dp
private val NARROW_CITIES_MAX_HEIGHT = 88.dp

/** То же с очень крупным шрифтом: видны строка города и край кнопки под ней. */
private val HUGE_CITIES_MAX_HEIGHT = 148.dp

/**
 * Шаг «Куда?» после выбора страны: карта, поверх неё — страна и поиск, внизу — предложенный город либо уже выбранные.
 * На повёрнутом экране всё это стоит сбоку от карты: иначе на неё не осталось бы высоты.
 */
@Composable
internal fun WhereStep(state: TripWizardState, model: TripWizardViewModel) {
    if (state.whereStage != WhereStage.Map) return CountryStep(state, model)
    val density = LocalDensity.current
    var topHeight by remember { mutableIntStateOf(0) }
    var bottomHeight by remember { mutableIntStateOf(0) }
    val suggesting = state.query.isNotBlank()
    val choosing = state.pick == null && state.cities.isNotEmpty()
    val search = remember { FocusRequester() }

    @Composable
    fun map(insets: PaddingValues, modifier: Modifier) {
        val focusManager = LocalFocusManager.current
        // Сам движок неудавшуюся карту не перезагружает: повтор создаёт её заново.
        key(state.mapAttempt) {
            CityPickerMap(
                cities = state.cities,
                colors = state.cityPalette,
                pick = state.pick,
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
        if (header) {
            WizardHeader(state, stringResource(Res.string.where_title), model::back)
            ChosenCountry(state, onBack = model::openCountries, onCancel = model::resetCountry)
        }
        RouteSearch(
            value = state.query,
            onValueChange = model::search,
            placeholder = stringResource(Res.string.where_search),
            modifier = Modifier.fillMaxWidth().searchPadding().focusRequester(search),
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            // С открытой клавиатурой высоты едва хватает на поиск и сами подсказки.
            val typing = WindowInsets.ime.getBottom(density) > 0
            Row {
                Surface {
                    Column(
                        Modifier.width(WIZARD_SIDE_WIDTH).fillMaxHeight()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
                            ),
                    ) {
                        top(header = !suggesting && !typing)
                        if (suggesting) {
                            Suggestions(state, model)
                        } else {
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState())
                                    .padding(horizontal = ScreenPadding, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                WherePanel(state, model, scrolls = false)
                                if (choosing) AddMoreButton(state, search::requestFocus)
                            }
                            if (choosing && !typing) PinnedBar { WizardNextButton(state, model::next) }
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
            // Отступ клавиатуры снаружи: он ограничивает список подсказок, а не растягивает панель.
            Surface(Modifier.align(Alignment.TopCenter).imePadding()) {
                Column {
                    // Подсказки в высоту не входят: карта под ними двигаться не должна.
                    Column(Modifier.onSizeChanged { topHeight = it.height }) { top() }
                    if (suggesting) Suggestions(state, model)
                }
            }
            if (!suggesting) {
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter)
                        // Над клавиатурой нужно только поле названия точки, остальное закрыло бы поиск.
                        .then(if (state.pick != null) Modifier.imePadding() else Modifier)
                        .onSizeChanged { bottomHeight = it.height }
                        // Поиск не закрывается: при крупном шрифте прокручивается содержимое, а кнопки остаются на месте.
                        .heightIn(max = maxHeight - with(density) { topHeight.toDp() }),
                ) {
                    PinnedBar {
                        if (choosing && !state.mapFailed) {
                            WherePanel(state, model, scrolls = true) { AddMoreButton(state, search::requestFocus) }
                        } else {
                            Column(
                                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                WherePanel(state, model, scrolls = false)
                            }
                        }
                        if (choosing) {
                            // С очень крупным шрифтом кнопка прокручивается вместе с городами: иначе карты не видно.
                            if (!isHugeText || state.mapFailed) AddMoreButton(state, search::requestFocus)
                            WizardNextButton(state, model::next)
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
    val padded = Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp)
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).verticalScroll(rememberScrollState())) {
        when {
            error != null -> Column(padded, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Failure(stringResource(Res.string.where_search_failed), error, model::retrySearch)
                SkipCities(state, model)
            }
            results == null -> Searching(padded)
            results.isEmpty() -> Column(padded) {
                RouteTitle(stringResource(Res.string.where_nothing), style = RouteText.t3)
                Hint(stringResource(if (state.country != null) Res.string.where_nothing_in_country else Res.string.where_nothing_hint))
            }
            else -> {
                results.forEachIndexed { index, city ->
                    CityText(
                        city,
                        Modifier.fillMaxWidth()
                            .clickable(role = Role.Button) {
                                focusManager.clearFocus()
                                model.pick(city)
                            }
                            .then(if (index < results.lastIndex) Modifier.bottomLine(ScreenPadding) else Modifier)
                            .heightIn(min = 52.dp)
                            .padding(horizontal = ScreenPadding, vertical = 10.dp),
                    )
                }
                SourceNote(stringResource(Res.string.where_source), padded)
            }
        }
    }
}

/** Нижняя часть шага: предложенный город, а без него — выбранные города или подсказка. */
@Composable
private fun ColumnScope.WherePanel(
    state: TripWizardState,
    model: TripWizardViewModel,
    scrolls: Boolean,
    addMore: @Composable () -> Unit = {},
) {
    val pick = state.pick
    when {
        pick != null -> PickCard(state, pick, model)
        // О незагрузившейся карте сказано ниже: просить нажать на неё незачем.
        state.cities.isEmpty() -> if (!state.mapFailed) Hint(stringResource(Res.string.where_hint))
        else -> ChosenCities(state, model, scrolls, addMore)
    }
    if (pick == null && state.mapFailed) {
        MapFailure(stringResource(Res.string.where_map_failed), model::retryMap)
    }
    SkipCities(state, model)
}

/** За ещё одним городом; когда больше добавить нельзя, кнопки нет. */
@Composable
private fun AddMoreButton(state: TripWizardState, onClick: () -> Unit) {
    if (state.citiesFull) return
    RouteButton(stringResource(Res.string.where_add_more), onClick, Modifier.fillMaxWidth(), ButtonKind.Second)
}

@Composable
private fun PickCard(state: TripWizardState, pick: CityPick, model: TripWizardViewModel) {
    Row(verticalAlignment = Alignment.Top) {
        // Экранный диктор сам прочтёт, что нашлось: взгляд и палец в это время на карте.
        Box(Modifier.weight(1f).padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            when (pick) {
                is CityPick.Loading -> Searching()
                is CityPick.Found -> Column {
                    pick.nearestTo?.let { near ->
                        Hint(
                            if (near.isEmpty()) {
                                stringResource(Res.string.where_nearest)
                            } else {
                                stringResource(Res.string.where_nearest_to, near)
                            },
                        )
                    }
                    RouteTitle(pick.city.name, style = RouteText.t2)
                    PlaceLine(pick.city, RouteText.t4Bold)
                    pick.city.population?.let { Hint(residentsCount(it)) }
                }
                is CityPick.Unnamed -> Column {
                    RouteTitle(stringResource(Res.string.where_unnamed), style = RouteText.t2)
                    Hint(stringResource(Res.string.where_unnamed_hint))
                }
                is CityPick.Failed ->
                    Failure(stringResource(Res.string.where_pick_failed), pick.error, model::retryPick)
            }
        }
        RouteIconButton(RouteIcons.Close, stringResource(Res.string.action_close), model::dismissPick)
    }
    when (pick) {
        is CityPick.Found -> if (state.contains(pick.city)) {
            ChosenMark(stringResource(Res.string.where_added))
        } else if (state.citiesFull) {
            Hint(stringResource(Res.string.where_full, MAX_TRIP_CITIES))
        } else {
            AddButton(enabled = true, onClick = model::addPicked)
        }
        is CityPick.Unnamed -> {
            RouteField(
                value = pick.name,
                onValueChange = model::namePoint,
                label = stringResource(Res.string.where_unnamed_name),
                error = pick.error?.resolve(),
                modifier = Modifier.fillMaxWidth(),
            )
            AddButton(enabled = pick.canAdd, onClick = model::addPicked)
        }
        is CityPick.Loading, is CityPick.Failed -> Unit
    }
}

@Composable
private fun AddButton(enabled: Boolean, onClick: () -> Unit) {
    RouteButton(stringResource(Res.string.where_add), onClick, Modifier.fillMaxWidth(), icon = RouteIcons.Plus, enabled = enabled)
}

/** Города поездки по порядку; [scrolls] — список сам ограничивает свою высоту, с очень крупным шрифтом в нём и [addMore]. */
@Composable
private fun ColumnScope.ChosenCities(
    state: TripWizardState,
    model: TripWizardViewModel,
    scrolls: Boolean,
    addMore: @Composable () -> Unit,
) {
    val cities = state.cities
    val colors = state.cityPalette
    val gap = Arrangement.spacedBy(4.dp)
    if (!scrolls) {
        Column(verticalArrangement = gap) {
            cities.forEachIndexed { index, city -> ChosenCity(index, city, colors[index], cities.size, model) }
        }
        return
    }
    val list = rememberLazyListState()
    // Добавленный город встаёт последним — его должно быть видно.
    LaunchedEffect(cities.size) { list.animateScrollToItem(cities.lastIndex) }
    val narrow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } < 340.dp
    val huge = isHugeText
    val height = when {
        !narrow -> CITIES_MAX_HEIGHT
        huge -> HUGE_CITIES_MAX_HEIGHT
        else -> NARROW_CITIES_MAX_HEIGHT
    }
    LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = height), list, verticalArrangement = gap) {
        itemsIndexed(cities, key = { _, city -> city.key }) { index, city ->
            Box(Modifier.animateItem()) { ChosenCity(index, city, colors[index], cities.size, model) }
        }
        if (huge) item { addMore() }
    }
}

/** Строка города на указателе его цвета. */
@Composable
private fun ChosenCity(index: Int, city: Destination, colors: CityColors, total: Int, model: TripWizardViewModel) {
    val route = LocalRouteColors.current
    OnSign(colors) {
        // Неактивная стрелка — того же цвета, что и остальные, только бледнее: серый на указателе не виден.
        CompositionLocalProvider(LocalRouteColors provides route.copy(mut = colors.onSign.copy(alpha = 0.45f))) {
            val sign = Modifier.fillMaxWidth().background(colors.sign, RouteShapes.Control).heightIn(min = 52.dp)
                .padding(start = 12.dp, top = 2.dp, end = 4.dp, bottom = 2.dp)

            @Composable
            fun name(modifier: Modifier) {
                NumberDisc(index + 1, CityColors(colors.onSign, colors.sign, colors.sign, colors.onSign))
                CityText(city, modifier.padding(horizontal = 12.dp), colors.onSign)
            }

            @Composable
            fun actions() {
                if (total > 1) {
                    RouteIconButton(
                        RouteIcons.Up, stringResource(Res.string.where_city_up, city.name), { model.moveCity(city.key, -1) },
                        enabled = index > 0,
                    )
                    RouteIconButton(
                        RouteIcons.Down, stringResource(Res.string.where_city_down, city.name), { model.moveCity(city.key, 1) },
                        enabled = index < total - 1,
                    )
                }
                RouteIconButton(
                    RouteIcons.Close, stringResource(Res.string.where_city_remove, city.name), { model.removeCity(city.key) },
                )
            }

            if (isHugeText) {
                // Рядом со стрелками страна не поместилась бы и в одно слово.
                Column(sign) {
                    Row(verticalAlignment = Alignment.CenterVertically) { name(Modifier.weight(1f)) }
                    Row(Modifier.align(Alignment.End)) { actions() }
                }
            } else {
                Row(sign, verticalAlignment = Alignment.CenterVertically) {
                    name(Modifier.weight(1f))
                    actions()
                }
            }
        }
    }
}

/** Название города и, если они известны, регион и страна. [lineColor] — цвет второй строки и контура флага. */
@Composable
internal fun CityText(city: Destination, modifier: Modifier = Modifier, lineColor: Color = LocalRouteColors.current.mut) {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        RouteTitle(city.name, style = RouteText.t3)
        PlaceLine(city, RouteText.t5, lineColor)
    }
}

/** Флаг, регион и страна города; чего нет, того не видно. */
@Composable
private fun PlaceLine(city: Destination, style: TextStyle, color: Color = LocalContentColor.current) {
    val text = city.placeLine() ?: return
    // Флаг стоит у первой строки: длинная область переносится на вторую.
    Row {
        val line = with(LocalDensity.current) { style.lineHeight.toDp() }
        CompositionLocalProvider(LocalContentColor provides color) {
            CountryFlag(
                city.countryCode,
                Modifier.padding(top = ((line - 15.dp) / 2).coerceAtLeast(0.dp), end = 8.dp),
                small = true,
            )
        }
        RouteTitle(text, style = style, color = color)
    }
}

/** «Калининградская область, Россия». Регион, названный как сам город, не повторяется. */
internal fun Destination.placeLine(): String? =
    listOfNotNull(region?.takeIf { it != name }, country).joinToString(", ").ifEmpty { null }

@Composable
private fun Searching(modifier: Modifier = Modifier) {
    Row(
        modifier.heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RouteSpinner()
        Hint(stringResource(Res.string.where_searching))
    }
}

@Composable
private fun Failure(title: String, reason: UiText, onRetry: () -> Unit) {
    Column {
        RouteTitle(title, style = RouteText.t3)
        Hint(reason.resolve())
        RouteTextButton(stringResource(Res.string.action_retry), onRetry)
    }
}

/** Выход для тех, у кого нет связи: дальше можно идти и без города. */
@Composable
private fun SkipCities(state: TripWizardState, model: TripWizardViewModel) {
    if (!state.canSkipCities) return
    Hint(stringResource(Res.string.where_skip_hint))
    RouteButton(stringResource(Res.string.where_skip), model::skipCities, Modifier.fillMaxWidth())
}
