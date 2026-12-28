package com.tripplanner.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.TripRepository
import com.tripplanner.model.Category
import com.tripplanner.model.Destination
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.model.Trip
import com.tripplanner.res.Res
import com.tripplanner.res.action_back
import com.tripplanner.res.action_collapse
import com.tripplanner.res.action_read_more
import com.tripplanner.res.catalog_add_to_trip
import com.tripplanner.res.day_number
import com.tripplanner.res.map_open_failed
import com.tripplanner.res.map_open_in
import com.tripplanner.res.place_add_to_day
import com.tripplanner.res.place_added
import com.tripplanner.res.place_address
import com.tripplanner.res.place_details
import com.tripplanner.res.place_failed
import com.tripplanner.res.place_hours
import com.tripplanner.res.place_on_map
import com.tripplanner.res.place_open_in_hint
import com.tripplanner.res.place_phone
import com.tripplanner.res.place_reviews
import com.tripplanner.res.place_slow
import com.tripplanner.res.place_website
import com.tripplanner.res.place_which_day
import com.tripplanner.res.place_which_trip
import com.tripplanner.res.place_wikipedia
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.CityDays
import com.tripplanner.ui.kit.IconButtonKind
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.NumberDisc
import com.tripplanner.ui.kit.OnSign
import com.tripplanner.ui.kit.PinnedBar
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteSheet
import com.tripplanner.ui.kit.RouteSnackbarHost
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.SectionTitle
import com.tripplanner.ui.kit.SignPlate
import com.tripplanner.ui.kit.StatusBarIcons
import com.tripplanner.ui.kit.bottomLine
import com.tripplanner.ui.kit.cityColors
import com.tripplanner.ui.kit.cityDays
import com.tripplanner.ui.kit.withHardSpaces
import kotlin.time.Clock
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

/**
 * @property today поездки, которые закончились раньше этого дня, лежат в архиве
 * @property trips все поездки пользователя, вместе с архивными: по их городам выбирается цвет страницы
 */
data class PlaceState(
    val today: LocalDate,
    val place: Load<Place> = Load(),
    /** Категория места из справочника: её название и группа; null — справочник не загрузился. */
    val category: Category? = null,
    val trips: List<Trip> = emptyList(),
    val message: UiText? = null,
) {
    /** Поездки, в которые место можно добавить. */
    val openTrips: List<Trip> get() = trips.filterNot { it.isArchived(today) }
}

class PlaceViewModel(
    private val placeId: String,
    private val catalog: CatalogRepository,
    private val trips: TripRepository,
    today: LocalDate = today(),
) : StateViewModel<PlaceState>(PlaceState(today)) {

    init {
        viewModelScope.launch {
            trips.observeTrips().collect { list -> update { it.copy(trips = list.map { summary -> summary.trip }) } }
        }
        load()
    }

    fun load() {
        update { it.copy(place = it.place.retry()) }
        launch(onError = { e -> update { it.copy(place = it.place.failed(e.toUiText())) } }) {
            val loaded = catalog.place(placeId)
            update { it.copy(place = it.place.ready(loaded)) }
            // Категория — дополнение: без неё карточка всё равно показывается.
            val category = runCatching { catalog.categories() }.getOrNull()
                ?.firstOrNull { it.slug == loaded.category }
            update { it.copy(category = category) }
        }
    }

    fun addToTrip(tripId: String, dayIndex: Int) {
        val place = current.place.value ?: return
        launch(onError = { e -> update { it.copy(message = e.toUiText()) } }) {
            trips.addPlace(tripId, place, dayIndex)
            update { it.copy(message = uiText(Res.string.place_added)) }
        }
    }

    fun mapsNotOpened() = update { it.copy(message = uiText(Res.string.map_open_failed)) }

    /** Экран снова виден: пока его не было, часть поездок могла закончиться. */
    fun setToday(today: LocalDate) = update { it.copy(today = today) }

    fun messageShown() = update { it.copy(message = null) }
}

/**
 * Страница места. Сверху — фотография до самого края экрана и указатель цвета города с названием;
 * ниже короткие сведения, описание, справочные сведения и карта.
 * Главное действие — добавить в поездку — закреплено внизу и видно при любой прокрутке.
 *
 * @param tripId и [dayIndex] заданы, когда карточку открыли при выборе места для дня
 *   поездки: тогда место добавляется сразу в этот день
 */
@Composable
fun PlaceScreen(
    placeId: String,
    tripId: String?,
    dayIndex: Int?,
    onBack: () -> Unit,
    model: PlaceViewModel = viewModel { with(AppGraph.instance) { PlaceViewModel(placeId, catalog, trips) } },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    TodayEffect(model, model::setToday)
    val place = state.place.value
    var choosingTrip by remember { mutableStateOf(false) }
    var choosingMap by rememberSaveable { mutableStateOf(false) }
    var choosingReviews by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        bottomBar = {
            if (place != null) {
                when {
                    tripId != null && dayIndex != null ->
                        AddButton(stringResource(Res.string.place_add_to_day, dayIndex + 1)) {
                            model.addToTrip(tripId, dayIndex)
                        }
                    // Без единой действующей поездки добавлять некуда — кнопка не показывается.
                    state.openTrips.isNotEmpty() ->
                        AddButton(stringResource(Res.string.catalog_add_to_trip)) { choosingTrip = true }
                }
            }
        },
        snackbarHost = { RouteSnackbarHost(snackbar) },
        // Фотография заходит под системную строку, верхний отступ учитывает сам экран.
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.exclude(WindowInsets.statusBars),
    ) { padding ->
        if (place == null) {
            PlaceLoading(state, model::load, onBack, Modifier.padding(padding))
        } else {
            PlaceContent(
                place = place,
                state = state,
                onBack = onBack,
                onOpenMaps = { choosingMap = true },
                onOpenReviews = { choosingReviews = true },
                modifier = Modifier.padding(padding),
            )
        }
    }

    if (choosingMap && place != null) {
        ExternalMapsDialog(GeoPoint(place.lat, place.lon), onDismiss = { choosingMap = false })
    }
    if (choosingReviews && place != null) {
        ReviewsSheet(place, onDismiss = { choosingReviews = false }, onFailed = model::mapsNotOpened)
    }
    if (choosingTrip) {
        TripDaySheet(
            trips = state.openTrips,
            onDismiss = { choosingTrip = false },
            onChosen = { chosenTrip, chosenDay ->
                choosingTrip = false
                model.addToTrip(chosenTrip, chosenDay)
            },
        )
    }
}

@Composable
private fun AddButton(text: String, onClick: () -> Unit) {
    PinnedBar { RouteButton(text, onClick, Modifier.fillMaxWidth(), icon = RouteIcons.Plus) }
}

/** Места ещё нет: заготовка до верхнего края, как у самой страницы, или объяснение под стрелкой. */
@Composable
private fun PlaceLoading(state: PlaceState, onRetry: () -> Unit, onBack: () -> Unit, modifier: Modifier) {
    val top = statusBarHeight() + BAR_HEIGHT
    Box(modifier.fillMaxSize()) {
        SkeletonOrProblem(
            problem = state.place.problem(Res.string.place_slow, Res.string.place_failed, onRetry),
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(top = top),
            resetKey = state.place.attempt,
        ) { Box(Modifier.offset(y = -top)) { PlaceDetailsSkeleton() } }
        FloatingBack(onBack)
    }
}

@Composable
private fun PlaceContent(
    place: Place,
    state: PlaceState,
    onBack: () -> Unit,
    onOpenMaps: () -> Unit,
    onOpenReviews: () -> Unit,
    modifier: Modifier,
) {
    val colors = cityColors(place.cityName(remember(state.trips) { state.trips.flatMap { it.cities() } }))
    val hasPhoto = place.imageUrl != null
    val barBottom = with(LocalDensity.current) { (statusBarHeight() + BAR_HEIGHT).toPx() }
    // Полоса закрывает указатель, как только он до неё доехал: иначе «Назад» лежала бы на названии.
    var signUnderBar by remember { mutableStateOf(false) }
    // Название в шапке появляется, когда крупное название уже уехало вверх.
    var titleInBar by remember { mutableStateOf(false) }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            SignOverPhoto(overlap = if (hasPhoto) 64.dp else 40.dp) {
                PlaceHero(place, state.category, colors)
                SignPlate(
                    colors,
                    Modifier
                        .padding(horizontal = ScreenPadding)
                        .onGloballyPositioned {
                            val top = it.positionInRoot().y
                            signUnderBar = top < barBottom
                            titleInBar = top + it.size.height < barBottom
                        },
                ) {
                    RouteTitle(place.name, Modifier.semantics { heading() }, RouteText.t1)
                    place.city?.let { RouteTitle(it, Modifier.padding(top = 4.dp), RouteText.t4Bold) }
                }
            }
            FlowRow(
                Modifier.padding(start = ScreenPadding, top = 8.dp, end = ScreenPadding, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                state.category?.let {
                    Detail(it.icon, LocalRouteColors.current.mut) { RouteTitle(it.name, style = RouteText.t5) }
                }
                Detail(RouteIcons.Clock, LocalRouteColors.current.ink) {
                    Text(formatDuration(place.visitDurationMin).withHardSpaces(), style = RouteText.t5Bold)
                }
            }
            place.description?.let { Description(it) }
            // Отзывы ищутся по названию: без него искать нечего.
            if (place.name.isNotBlank()) {
                RouteButton(
                    stringResource(Res.string.place_reviews),
                    onOpenReviews,
                    Modifier.padding(start = ScreenPadding, top = 12.dp, end = ScreenPadding).fillMaxWidth(),
                    kind = ButtonKind.Second,
                    icon = RouteIcons.Link,
                )
            }

            val facts = placeFacts(place)
            if (facts.isNotEmpty()) {
                Heading(stringResource(Res.string.place_details))
                facts.forEach { FactRow(it) }
            }

            Heading(stringResource(Res.string.place_on_map))
            PlannerMap(
                markers = listOf(MapMarker(place.id, place.lat, place.lon, colors = colors)),
                compact = true,
                modifier = Modifier
                    .padding(horizontal = ScreenPadding)
                    .fillMaxWidth()
                    .height(180.dp)
                    .clip(RouteShapes.Control),
            )
            RouteRow(
                title = stringResource(Res.string.map_open_in),
                subtitle = stringResource(Res.string.place_open_in_hint),
                icon = RouteIcons.Map,
                onClick = onOpenMaps,
                arrow = true,
                divider = false,
            )
            Spacer(Modifier.height(16.dp))
        }
        PlaceBar(place.name.takeIf { titleInBar }, signUnderBar, colors, hasPhoto, onBack)
    }
}

@Composable
private fun Heading(text: String) {
    SectionTitle(text, Modifier.padding(start = ScreenPadding, top = 20.dp, end = ScreenPadding, bottom = 8.dp))
}

private fun Trip.cities(): List<Destination> = destinations.orEmpty().map { it.toDestination() }

/** Снимок места, а без него — цвет города и значок категории. На повёрнутом экране ниже: иначе он занял бы всё. */
@Composable
private fun PlaceHero(place: Place, category: Category?, colors: CityColors) {
    val screen = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val url = place.imageUrl
    val area = Modifier.fillMaxWidth().height(minOf(if (url != null) 304.dp else 184.dp, screen * MAX_HERO))
    if (url == null) {
        // Значок — между системной строкой и указателем, а не под ними.
        Box(area.background(colors.sign).padding(top = statusBarHeight(), bottom = 40.dp)) {
            PlacePhotoFallback(category, colors, Modifier.fillMaxSize(), HERO_ICON)
        }
    } else {
        NetworkImage(
            url = LocalImageUrls.current.full(url),
            contentDescription = place.name,
            modifier = area,
            fallback = { PlacePhotoFallback(category, colors, Modifier.fillMaxSize(), HERO_ICON) },
        )
    }
}

private const val MAX_HERO = 0.55f
private val HERO_ICON = 64.dp

/** Снимок и указатель под ним, который заходит на снимок на [overlap]. */
@Composable
private fun SignOverPhoto(overlap: Dp, content: @Composable () -> Unit) {
    Layout(content) { (photo, sign), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val above = photo.measure(loose)
        val below = sign.measure(loose)
        val y = above.height - overlap.roundToPx()
        layout(constraints.maxWidth, y + below.height) {
            above.place(0, 0)
            below.place(0, y)
        }
    }
}

@Composable
private fun statusBarHeight(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

/** Место под кнопку «Назад» ниже системной строки. */
private val BAR_HEIGHT = 60.dp

/**
 * То, что лежит поверх страницы: полоса под системной строкой и кнопка «Назад».
 *
 * @param title название места, когда указатель с ним прокручен; null — он ещё виден
 * @param solid указатель доехал до полосы: она становится сплошной
 */
@Composable
private fun PlaceBar(title: String?, solid: Boolean, colors: CityColors, hasPhoto: Boolean, onBack: () -> Unit) {
    val onCity = solid || !hasPhoto
    val fill = if (onCity) colors.sign else LocalRouteColors.current.bg
    val content = if (onCity) colors.onSign else LocalRouteColors.current.ink
    StatusBarIcons(light = content.luminance() > 0.5f)
    if (!solid) {
        Box(Modifier.fillMaxWidth().height(statusBarHeight()).background(fill.copy(alpha = 0.86f)))
        FloatingBack(onBack)
        return
    }
    OnSign(colors) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(fill)
                .statusBarsPadding()
                .heightIn(min = BAR_HEIGHT)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RouteIconButton(RouteIcons.Back, stringResource(Res.string.action_back), onBack)
            // Полное название осталось на указателе, здесь — напоминание в одну строку.
            title?.let {
                Text(
                    it,
                    Modifier.weight(1f).padding(start = 4.dp, end = 12.dp),
                    style = RouteText.t3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FloatingBack(onBack: () -> Unit) {
    RouteIconButton(
        RouteIcons.Back,
        stringResource(Res.string.action_back),
        onBack,
        Modifier.statusBarsPadding().padding(start = ScreenPadding, top = 8.dp),
        kind = IconButtonKind.Surface,
    )
}

/** Описание места. Длинное показывается началом и раскрывается по нажатию. */
@Composable
private fun Description(text: String) {
    var expanded by remember { mutableStateOf(false) }
    var overflows by remember { mutableStateOf(false) }
    Column(Modifier.animateContentSize().padding(horizontal = ScreenPadding)) {
        Text(
            text.withHardSpaces(),
            style = RouteText.t4,
            maxLines = if (expanded) Int.MAX_VALUE else DESCRIPTION_LINES,
            overflow = TextOverflow.Ellipsis,
            // Свёрнутый текст сам сообщает, поместился ли он целиком.
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
        )
        if (overflows || expanded) {
            RouteTextButton(
                stringResource(if (expanded) Res.string.action_collapse else Res.string.action_read_more),
                { expanded = !expanded },
            )
        }
    }
}

private const val DESCRIPTION_LINES = 6

/**
 * Справочное сведение о месте.
 *
 * @property lines значение; несколько строк — например, часы работы по дням
 * @property link адрес, который открывается по нажатию, либо null
 */
private class PlaceFact(val icon: ImageVector, val label: String, val lines: List<String>, val link: String? = null)

/** Сведения, которые у места есть: чего сервер не прислал, того в списке нет. */
@Composable
private fun placeFacts(place: Place): List<PlaceFact> = buildList {
    place.address?.let { add(PlaceFact(RouteIcons.Pin, stringResource(Res.string.place_address), listOf(it))) }
    place.openingHours?.let {
        add(PlaceFact(RouteIcons.Clock, stringResource(Res.string.place_hours), formatOpeningHours(it)))
    }
    place.phone?.let { phones ->
        for (phone in splitPhones(phones)) {
            add(PlaceFact(RouteIcons.Call, stringResource(Res.string.place_phone), listOf(phone), phoneUri(phone)))
        }
    }
    // Показывается только имя сайта: полный адрес с закодированной кириллицей нечитаем.
    place.website?.let { add(PlaceFact(RouteIcons.Link, stringResource(Res.string.place_website), listOf(siteName(it)), it)) }
    place.wikipediaUrl?.let {
        add(PlaceFact(RouteIcons.Info, stringResource(Res.string.place_wikipedia), listOf(siteName(it)), it))
    }
}

private fun siteName(url: String): String = url.substringAfter("://").substringBefore("/").removePrefix("www.")

@Composable
private fun FactRow(fact: PlaceFact) {
    val uriHandler = LocalUriHandler.current
    val link = fact.link
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (link != null) {
                    Modifier.clickable(role = Role.Button) { runCatching { uriHandler.openUri(link) } }
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .bottomLine(ScreenPadding)
            .heightIn(min = 48.dp)
            .padding(horizontal = ScreenPadding, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RouteIcon(fact.icon, null)
        Column(Modifier.weight(1f)) {
            Text(fact.label, style = RouteText.t5, color = LocalRouteColors.current.mut)
            for (line in fact.lines) {
                Text(
                    line.withHardSpaces(),
                    style = RouteText.t4Bold,
                    textDecoration = if (link != null) TextDecoration.Underline else null,
                )
            }
        }
    }
}

/** Выбор поездки, затем дня в ней. Шторка открывается только по просьбе пользователя добавить место. */
@Composable
private fun TripDaySheet(trips: List<Trip>, onDismiss: () -> Unit, onChosen: (tripId: String, dayIndex: Int) -> Unit) {
    var trip by remember { mutableStateOf<Trip?>(null) }
    val chosen = trip
    RouteSheet(
        title = stringResource(if (chosen == null) Res.string.place_which_trip else Res.string.place_which_day),
        onDismiss = onDismiss,
    ) {
        if (chosen == null) {
            trips.forEachIndexed { index, candidate ->
                RouteRow(
                    title = candidate.title,
                    subtitle = formatDateRange(candidate.startDate, candidate.endDate),
                    leading = { TripStripe(candidate.coloredDays()) },
                    onClick = { trip = candidate },
                    divider = index < trips.lastIndex,
                )
            }
        } else {
            val cities = chosen.coloredDays()
            for (part in cities) {
                part.days.forEachIndexed { index, date ->
                    val day = part.firstDay + index
                    RouteRow(
                        title = stringResource(Res.string.day_number, day + 1),
                        subtitle = listOfNotNull(date.weekdayDayMonth(), part.city).joinToString(),
                        // Число названо и в самой строке.
                        leading = { NumberDisc(date.day, part.colors, Modifier.clearAndSetSemantics {}) },
                        onClick = { onChosen(chosen.id, day) },
                        divider = part !== cities.last() || index < part.days.lastIndex,
                    )
                }
            }
        }
    }
}

@Composable
private fun Trip.coloredDays(): List<CityDays> {
    val days = remember(this) { tripDays(startDate, endDate) }
    return cityDays(days, remember(this) { citiesByDay(destinations.orEmpty(), days.size) })
}

/** Цвета городов поездки по порядку. */
@Composable
private fun TripStripe(cities: List<CityDays>) {
    Column(Modifier.size(12.dp, 40.dp).clip(RouteShapes.Mark)) {
        for (city in cities) Box(Modifier.weight(1f).fillMaxWidth().background(city.colors.line))
    }
}
