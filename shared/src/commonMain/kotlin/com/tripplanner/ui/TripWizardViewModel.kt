package com.tripplanner.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.tripplanner.data.ApiException
import com.tripplanner.data.AreaRepository
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.DestinationRepository
import com.tripplanner.data.MAX_DESTINATION_NAME_LENGTH
import com.tripplanner.data.MAX_START_NAME_LENGTH
import com.tripplanner.data.MAX_TRIP_DAYS
import com.tripplanner.data.MAX_TRIP_TITLE_LENGTH
import com.tripplanner.data.PlannedTripItem
import com.tripplanner.data.TripRepository
import com.tripplanner.data.isTemporary
import com.tripplanner.data.limitInput
import com.tripplanner.data.normalizeLongitude
import com.tripplanner.data.symbolCount
import com.tripplanner.data.takeSymbols
import com.tripplanner.model.Category
import com.tripplanner.model.Country
import com.tripplanner.model.Destination
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Hotel
import com.tripplanner.model.Pace
import com.tripplanner.model.Place
import com.tripplanner.model.PointAddress
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.TripDestination
import com.tripplanner.model.TripPlan
import com.tripplanner.model.TripPlanDestination
import com.tripplanner.model.TripPlanRequest
import com.tripplanner.model.TripStart
import com.tripplanner.res.Res
import com.tripplanner.res.area_error_request
import com.tripplanner.res.country_unavailable
import com.tripplanner.res.plan_error_busy
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.Page
import com.tripplanner.ui.base.PagedList
import com.tripplanner.ui.base.PagedLoader
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import io.ktor.http.HttpStatusCode
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/**
 * Шаги мастера в том порядке, в каком их проходит пользователь. Какие из них нужны этой поездке,
 * решает [TripWizardState.steps], когда с шага можно идти дальше — [TripWizardState.canGoOn],
 * что на нём показать — [TripWizardScreen].
 */
enum class WizardStep { Where, When, Start, Fill, Interests, Travel, Plan, Name }

/** Чем занят шаг «Куда?»: сначала выбирают страну, потом город на карте. */
enum class WhereStage { Country, Map }

/**
 * Куда перевести карту.
 *
 * @property zoom масштаб; null — не дальше, чем нужно, чтобы разглядеть город
 */
data class MapFocus(val point: GeoPoint, val zoom: Double? = null)

/** Чем занят шаг «Откуда начинаем?»: выбором способа, поиском отеля или точкой на карте. */
enum class StartMode { Options, Hotel, Point }

/** Что откроет главная кнопка шага: об этом говорит её подпись, это же делает [TripWizardViewModel.next]. */
sealed interface NextScreen {
    /** Дни по городам: второй экран шага «Когда?». */
    data object CityDays : NextScreen

    /** Тот же вопрос о следующем городе. */
    data class CityStart(val city: Destination) : NextScreen
    data class Step(val step: WizardStep) : NextScreen
    data object Save : NextScreen
}

/** Кто наполняет поездку: приложение подбирает места или пользователь добавляет их сам. */
enum class TripFill { Auto, Manual }

/** Почему подобрать места нельзя. */
enum class AutoFillProblem { NoCity, TooLong, Offline }

/** Что пользователь указал на карте или в поиске, но ещё не добавил в поездку. */
sealed interface CityPick {
    val point: GeoPoint

    /** Сервер ищет город для этой точки. */
    data class Loading(override val point: GeoPoint) : CityPick

    /**
     * @property nearestTo название, рядом с которым найден этот город: сам указанный пункт слишком
     *   мал для справочника; пусто — нажали мимо подписей; null — найден именно тот, что указан
     */
    data class Found(val city: Destination, val nearestTo: String? = null) : CityPick {
        override val point: GeoPoint get() = city.point
    }

    /** Рядом нет ни одного города: саму точку можно взять, если назвать её. */
    data class Unnamed(
        override val point: GeoPoint,
        val name: String = "",
        val saving: Boolean = false,
        val error: UiText? = null,
    ) : CityPick {
        val canAdd: Boolean get() = name.isNotBlank() && !saving
    }

    data class Failed(override val point: GeoPoint, val error: UiText) : CityPick
}

/** Остановка в городе: с какого дня и на сколько дней. */
data class CityStay(val city: Destination, val start: LocalDate, val days: Int) {
    val end: LocalDate get() = start.plus(days - 1, DateTimeUnit.DAY)
}

/**
 * @property countries страны для выбора
 * @property country в какой стране ищут город; null — по всему миру
 * @property countryQuery что ищут в списке стран
 * @property results найденное по [query]; null — ответа ещё не было
 * @property pick город или точка, предложенные к добавлению
 * @property focus куда перевести карту; экран сообщает, что перевёл
 * @property requestFailed последний запрос не удался: шаг «Куда?» можно пропустить
 * @property mapFailed карта не загрузилась: города остаётся искать по названию
 * @property mapAttempt которая по счёту попытка загрузить карту
 * @property today сегодняшний день: раньше него поездка не начинается
 * @property end null, пока выбран только первый день: такая поездка — на один день
 * @property pickingDates на шаге «Когда?» открыт календарь, а не распределение дней
 * @property datesConfirmed даты уже подтверждали: к распределению можно вернуться
 * @property ownDays дни, расставленные вручную, по [Destination.key]
 * @property areas загрузка мест городов, по [Destination.key]
 * @property startCity о каком по счёту городе спрашивает шаг «Откуда начинаем?»
 * @property starts откуда начинается день в городе, по [Destination.key]
 * @property undecided города, для которых ответили «Пока не знаю»: день начнётся с первого места
 * @property viewedHotel отель, открытый на карте поверх вопроса или списка отелей
 * @property startPoint куда смотрит метка на карте
 * @property addresses адреса точек, о которых сервер уже ответил
 * @property fill null — ещё не выбрано
 * @property interests коды выбранных категорий
 * @property profileChosen способ передвижения выбрали сами, а не оставили предложенный
 * @property suggestion последний план от сервера вместе с запросом; действителен ли он, решает [plan]
 * @property removed места плана, которые пользователь убрал: ключи [stopKey]
 * @property removedFrom запрос того плана, из которого места убраны: к другому плану это не относится
 * @property durations изменённое время посещения в минутах, по [stopKey]
 * @property durationsFrom запрос плана, к которому [durations] относится
 * @property included важные места, добавленные в план, по [Destination.key]
 * @property change последнее добавление или отмена такого места, если оно идёт или не удалось
 * @property waiting пользователь решил дождаться загрузки мест
 * @property withoutPlan план не дождались: поездка сохраняется пустой
 * @property ownTitle название, которое ввёл пользователь; null — по городам
 * @property createdTripId поездка сохранена — экрану пора открыть её
 * @property confirmingExit спросить, терять ли начатый выбор
 * @property closed мастер пора закрыть
 */
data class TripWizardState(
    val step: WizardStep = WizardStep.Where,
    val whereStage: WhereStage = WhereStage.Country,
    val countries: Load<List<Country>> = Load(),
    val country: Country? = null,
    val countryQuery: String = "",
    val cities: List<Destination> = emptyList(),
    val query: String = "",
    val results: List<Destination>? = null,
    val searchError: UiText? = null,
    val pick: CityPick? = null,
    val focus: MapFocus? = null,
    val requestFailed: Boolean = false,
    val mapFailed: Boolean = false,
    val mapAttempt: Int = 0,
    val today: LocalDate? = null,
    val start: LocalDate? = null,
    val end: LocalDate? = null,
    val pickingDates: Boolean = true,
    val datesConfirmed: Boolean = false,
    val ownDays: Map<String, Int> = emptyMap(),
    val areas: Map<String, AreaLoad> = emptyMap(),
    val startCity: Int = 0,
    val startMode: StartMode = StartMode.Options,
    val starts: Map<String, TripStart> = emptyMap(),
    val undecided: Set<String> = emptySet(),
    val hotelQuery: String = "",
    val hotels: PagedList<Hotel> = PagedList(),
    val viewedHotel: Hotel? = null,
    val startPoint: GeoPoint? = null,
    val startPointName: String = "",
    val addresses: Map<GeoPoint, PointAddress> = emptyMap(),
    val fill: TripFill? = null,
    val categories: Load<List<Category>> = Load(),
    val interests: Set<String> = emptySet(),
    val profile: TravelProfile = TravelProfile.Foot,
    val profileChosen: Boolean = false,
    val pace: Pace = Pace.Normal,
    val suggestion: PlanSuggestion? = null,
    val planError: UiText? = null,
    val removed: Set<String> = emptySet(),
    val removedFrom: TripPlanRequest? = null,
    val durations: Map<String, Int> = emptyMap(),
    val durationsFrom: TripPlanRequest? = null,
    val included: Map<String, List<IncludedPlace>> = emptyMap(),
    val change: PlaceChange? = null,
    val waiting: Boolean = false,
    val withoutPlan: Boolean = false,
    val ownTitle: String? = null,
    val saving: Boolean = false,
    val saveError: UiText? = null,
    val createdTripId: String? = null,
    val confirmingExit: Boolean = false,
    val closed: Boolean = false,
) {
    /** Шаги этой поездки. Пока способ не выбран, считаются все: их станет меньше, а не больше. */
    val steps: List<WizardStep>
        get() {
            // На первом шаге города ещё впереди, а без них дальше идут, только когда нет связи.
            val withCity = cities.isNotEmpty() || step == WizardStep.Where
            return WizardStep.entries.filter { step ->
                when (step) {
                    WizardStep.Start -> withCity
                    WizardStep.Interests, WizardStep.Travel, WizardStep.Plan -> withCity && fill != TripFill.Manual
                    else -> true
                }
            }
        }

    /** null — ещё не решено: после «Как заполнить поездку?» путь зависит от ответа. */
    val nextScreen: NextScreen?
        get() = when {
            step == WizardStep.When && showsCalendar && cities.size > 1 -> NextScreen.CityDays
            step == WizardStep.Start && startCity < cities.lastIndex -> NextScreen.CityStart(cities[startCity + 1])
            step == WizardStep.Fill && fill == null -> null
            else -> steps.getOrNull(steps.indexOf(step) + 1)?.let(NextScreen::Step) ?: NextScreen.Save
        }

    /** Страны, в одном из названий которых есть [countryQuery]; первыми — те, что с него начинаются. */
    val foundCountries: List<Country>
        get() {
            val text = countryQuery.trim().comparable()
            fun Country.names() = (aliases + name).map { it.comparable() }
            return countries.value.orEmpty().filter { country -> country.names().any { text in it } }
                .sortedByDescending { country -> country.names().any { it.startsWith(text) } }
        }

    val searching: Boolean get() = query.isNotBlank() && results == null && searchError == null

    /** Без сети город не выбрать, поэтому шаг не должен держать пользователя. */
    val canSkipCities: Boolean get() = (requestFailed || mapFailed) && cities.isEmpty()

    val lastDay: LocalDate? get() = end ?: start

    /** Длина поездки в днях; null — даты не выбраны. */
    val length: Int? get() = if (start != null) start.daysUntil(lastDay ?: start) + 1 else null
    val tooLong: Boolean get() = length.let { it != null && it > MAX_TRIP_DAYS }

    /** Дней меньше, чем городов: на каждый нужен хотя бы один. */
    val tooFewDays: Boolean get() = length.let { it != null && it < cities.size }

    /** Первый день уже прошёл: такая дата остаётся в черновике, к которому вернулись позже. */
    val startsInPast: Boolean get() = start != null && today != null && start < today
    val datesFit: Boolean get() = length != null && !startsInPast && !tooLong && !tooFewDays

    /** Распределять дни нужно, только когда городов несколько. */
    val showsCalendar: Boolean get() = pickingDates || cities.size <= 1

    /** Города по дням поездки. Пусто — нет дат или городов либо даты не подходят. */
    val stays: List<CityStay>
        get() {
            if (start == null || !datesFit) return emptyList()
            var day: LocalDate = start
            return cities.zip(cityDays()) { city, days ->
                CityStay(city, day, days).also { day = day.plus(days, DateTimeUnit.DAY) }
            }
        }

    /** Расставленное вручную действует, пока подходит к этим же городам и длине поездки. */
    internal fun cityDays(): List<Int> {
        val total = length ?: return emptyList()
        val own = cities.mapNotNull { ownDays[it.key] }
        return if (own.size == cities.size && own.sum() == total) own else splitDays(total, cities.size)
    }

    /** Можно ли с текущего шага идти дальше. */
    val canGoOn: Boolean
        get() = when (step) {
            WizardStep.Where -> cities.isNotEmpty()
            WizardStep.When -> datesFit
            WizardStep.Start -> asked.let { it != null && (it.key in starts || it.key in undecided) }
            WizardStep.Interests, WizardStep.Travel -> true
            WizardStep.Fill -> fill == TripFill.Manual || (fill == TripFill.Auto && autoFillProblem == null)
            WizardStep.Plan -> plannedDays.any { it.stops.isNotEmpty() }
            WizardStep.Name -> !saving && title.isNotBlank() && title.symbolCount() <= MAX_TRIP_TITLE_LENGTH
        }

    /** Есть что терять при выходе. */
    val started: Boolean get() = cities.isNotEmpty() || start != null

    /** Больше городов сервер в поездку не примет. */
    val citiesFull: Boolean get() = cities.size >= MAX_TRIP_CITIES

    fun contains(city: Destination): Boolean = cities.any { it.key == city.key }

    /** Город, о котором спрашивает шаг «Откуда начинаем?». */
    val asked: Destination? get() = cities.getOrNull(startCity)

    /** Точка старта в городе, о котором спрашивает шаг, если это отель. */
    val chosenHotel: TripStart? get() = asked?.let { starts[it.key] }?.takeIf { it.kind == TripWizardViewModel.HOTEL }

    /** Адрес точки под меткой; null — ещё не получен или его нет. */
    val startPointAddress: PointAddress? get() = startPoint?.let { addresses[it.normalized()] }?.takeIf { it.address != null }

    /** Как назвать точку старта в городе: своей подписью, а без неё — адресом. */
    fun startName(city: Destination): String? = starts[city.key]?.let { it.name ?: addresses[it.point]?.address }

    /** Чем подписать адрес, которым названо начало дня в городе; null — адреса там нет. */
    fun addressSource(city: Destination): String? {
        val start = starts[city.key]?.takeIf { it.name == null } ?: return null
        return addresses[start.point]?.takeIf { it.address != null }?.attribution
    }

    /** Почему нельзя подобрать места; null — можно. */
    val autoFillProblem: AutoFillProblem?
        get() = when {
            cities.isEmpty() -> AutoFillProblem.NoCity
            length.let { it != null && it > MAX_PLAN_DAYS } -> AutoFillProblem.TooLong
            cities.any { areas[it.key]?.offline == true } -> AutoFillProblem.Offline
            else -> null
        }

    /** Места всех городов загружены: можно подбирать план. */
    val areasReady: Boolean get() = cities.isNotEmpty() && cities.all { areas[it.key]?.ready == true }

    /** Запрос плана для сделанного выбора; null — места ещё не загружены или дат нет. */
    internal fun planRequest(): TripPlanRequest? {
        val stays = stays
        if (!areasReady || stays.isEmpty()) return null
        return TripPlanRequest(
            destinations = stays.map { stay ->
                val area = areas.getValue(stay.city.key).area
                TripPlanDestination(
                    areaId = area?.id,
                    name = stay.city.name,
                    lat = stay.city.lat,
                    lon = stay.city.lon,
                    radiusKm = area?.radiusKm ?: stay.city.radiusKm,
                    days = stay.days,
                    start = starts[stay.city.key]?.point,
                )
            },
            interests = interests.sorted(),
            profile = profile,
            pace = pace,
            includePlaceIds = cities.flatMap { included[it.key].orEmpty() }.map { it.id },
        )
    }

    /**
     * План для сделанного сейчас выбора. Подобранный по другим городам, дням или ответам и тот, для
     * которого места ещё не загружены, не показывается и не сохраняется.
     */
    val plan: TripPlan? get() = suggestion?.takeIf { it.request == planRequest() }?.plan

    /** Убранное из нынешнего плана. */
    internal val removedNow: Set<String> get() = if (removedFrom == suggestion?.request) removed else emptySet()

    /** Изменённое время посещения в нынешнем плане. */
    internal val durationsNow: Map<String, Int> get() = if (durationsFrom == suggestion?.request) durations else emptyMap()

    /** Дни подобранного плана с правками пользователя: без убранных мест и с его временем посещения. */
    val plannedDays: List<PlannedDay>
        get() = plan?.days.orEmpty().map { day ->
            day.edited(removedNow, durationsNow, fromStart = cities.getOrNull(day.destinationIndex)?.key in starts)
        }

    /** Важные места города, которых в плане нет. Добавленные перечислены отдельно — в [included]. */
    fun highlights(cityIndex: Int): List<Place> {
        val added = cities.getOrNull(cityIndex)?.let { included[it.key] }.orEmpty().map { it.id }
        return plan?.highlights.orEmpty().filter { it.destinationIndex == cityIndex && it.place.id !in added }.map { it.place }
    }

    /** Больше важных мест сервер в план не примет. */
    val includedFull: Boolean get() = cities.sumOf { included[it.key].orEmpty().size } >= MAX_INCLUDED_PLACES

    /**
     * Пешком на этот день ничего не подобралось, хотя у города есть места, не попавшие в план:
     * возможно, до них можно доехать.
     */
    fun carMayHelp(dayIndex: Int): Boolean {
        val days = plan?.days.orEmpty()
        val day = days.find { it.dayIndex == dayIndex } ?: return false
        if (profile != TravelProfile.Foot || day.stops.isNotEmpty()) return false
        val places = cities.getOrNull(day.destinationIndex)?.let { areas[it.key]?.area?.placesCount } ?: 0
        return places > days.filter { it.destinationIndex == day.destinationIndex }.sumOf { it.stops.size }
    }

    /** Города поездки в том виде, в каком она их хранит. */
    internal fun destinations(): List<TripDestination> = stays.map { stay ->
        val city = stay.city
        TripDestination(
            destinationId = city.id?.toLong(),
            name = city.name,
            region = city.region,
            countryCode = city.countryCode,
            country = city.country,
            lat = city.lat,
            lon = city.lon,
            // Не найдя мест рядом, сервер расширяет круг: в каталоге поездки должны быть те же места.
            radiusKm = areas[city.key]?.area?.radiusKm ?: city.radiusKm,
            days = stay.days,
            // Отдельного поля для адреса у поездки нет: он хранится как название точки.
            start = starts[city.key]?.copy(name = startName(city)),
        )
    }

    /** Способ передвижения для поездки; null — о нём не спрашивали и его не выбирали. */
    internal val tripProfile: TravelProfile? get() = profile.takeIf { profileChosen || fill == TripFill.Auto }

    /** Название поездки: введённое, а пока его нет — по городам. */
    val title: String get() = ownTitle ?: suggestedTitle(cities.map { it.name })
}

/**
 * «Москва», «Токио и Киото», «Токио, Киото и Хиросима», «Рим, Осло и ещё 2 города».
 * Дат в нём нет: они и так стоят рядом с названием. Без городов предложить нечего.
 */
internal fun suggestedTitle(cities: List<String>): String {
    val names = when (cities.size) {
        0, 1, 2 -> cities.joinToString(" и ")
        3 -> "${cities[0]}, ${cities[1]} и ${cities[2]}"
        else -> "${cities[0]}, ${cities[1]} и ещё ${citiesCount(cities.size - 2)}"
    }
    return names.takeSymbols(MAX_TRIP_TITLE_LENGTH)
}

/** Чтобы сравнивать названия без оглядки на регистр и букву «ё». */
private fun String.comparable() = lowercase().replace('ё', 'е')

/**
 * Где искать город после нажатия на [city]: в его стране, а если она не указана — по всему миру.
 * О точке, которой нет в справочнике, страна неизвестна, и выбор не меняется.
 */
private fun TripWizardState.countryAfter(city: Destination?): Country? = when {
    country == null || city?.id == null || city.countryCode == country.code -> country
    city.countryCode == null -> null
    else -> countries.value?.find { it.code == city.countryCode }
        ?: city.country?.let { Country(city.countryCode, it, city.lat, city.lon) }
}

/** Состояние в день [today]. С датой в прошлом мастер возвращается к календарю, где бы он ни был. */
private fun TripWizardState.onDay(today: LocalDate): TripWizardState {
    val state = copy(today = today)
    if (!state.startsInPast || step < WizardStep.When || saving || createdTripId != null) return state
    return state.copy(step = WizardStep.When, pickingDates = true, waiting = false, withoutPlan = false)
}

/** Состояние с новым планом. Время посещения меняли в другом плане — оно сбрасывается. */
private fun TripWizardState.withPlan(suggestion: PlanSuggestion) = copy(
    suggestion = suggestion,
    durations = if (durationsFrom == suggestion.request) durations else emptyMap(),
)

/** Точка, адрес которой нужен на шаге «Откуда начинаем?»: под меткой или уже выбранная. */
private fun TripWizardState.addressedPoint(): GeoPoint? {
    val city = asked?.takeIf { step == WizardStep.Start } ?: return null
    return when (startMode) {
        StartMode.Point -> startPoint?.normalized()
        StartMode.Options -> starts[city.key]?.takeIf { it.kind == TripWizardViewModel.POINT }?.point
        StartMode.Hotel -> null
    }
}

private fun GeoPoint.normalized() = copy(lon = normalizeLongitude(lon))

/** Ближе метра: на карте это одна и та же точка. */
private fun GeoPoint.isNear(other: GeoPoint) = abs(lat - other.lat) < SAME_POINT_DEG && abs(lon - other.lon) < SAME_POINT_DEG

private const val SAME_POINT_DEG = 1e-5

/** Городов в поездке: больше сервер не примет. */
internal const val MAX_TRIP_CITIES = 20

/** Важных мест, добавленных в план: больше сервер не примет. */
internal const val MAX_INCLUDED_PLACES = 20

/** Дней, на которые сервер подбирает план: на всю поездку, а не на город. */
internal const val MAX_PLAN_DAYS = 30

/** Делит дни поровну; остаток достаётся первым городам по порядку. */
internal fun splitDays(days: Int, cities: Int): List<Int> =
    List(cities) { index -> days / cities + if (index < days % cities) 1 else 0 }

/**
 * Прибавляет городу день или убирает его. Сумма не меняется: день берётся у ближайшего
 * следующего города, а если там взять нечего — у предыдущего; лишний отдаётся соседу.
 *
 * @return null — так изменить нельзя: у города остался бы ноль дней
 */
internal fun shiftDay(days: List<Int>, index: Int, more: Boolean): List<Int>? {
    val others = (index + 1..days.lastIndex) + (index - 1 downTo 0)
    val other = if (more) {
        others.firstOrNull { days[it] > 1 }
    } else {
        others.firstOrNull()?.takeIf { days[index] > 1 }
    } ?: return null
    val delta = if (more) 1 else -1
    return days.mapIndexed { i, count ->
        when (i) {
            index -> count + delta
            other -> count - delta
            else -> count
        }
    }
}

/**
 * Мастер новой поездки: по одному вопросу на шаг. Выбор хранится здесь, поэтому возврат его не
 * теряет, а копия в [saved] переживает и выгрузку приложения системой.
 *
 * @param interests интересы, отмеченные заранее: вошедшего — из профиля, гостя — с устройства
 * @param currentDate сегодняшний день
 */
class TripWizardViewModel(
    private val destinations: DestinationRepository,
    private val areas: AreaRepository,
    private val catalog: CatalogRepository,
    private val trips: TripRepository,
    interests: List<String>,
    private val saved: SavedStateHandle = SavedStateHandle(),
    private val currentDate: () -> LocalDate = ::today,
) : StateViewModel<TripWizardState>(
    (saved.get<String>(SAVED_KEY)?.let(WizardSnapshot::decode)?.state ?: TripWizardState(interests = interests.toSet()))
        .onDay(currentDate()),
) {
    /** Где стоит карта: к ней возвращаются с других шагов и после поворота экрана. */
    var camera: MapCamera = saved.get<String>(SAVED_KEY)?.let(WizardSnapshot::decode)?.camera ?: START_CAMERA
        private set

    private var loadingCountries: Job? = null
    private var searching: Job? = null
    private var resolving: Job? = null
    private var planning: Job? = null
    private var changing: Job? = null
    private var addressing: Job? = null
    private var addressingFor: GeoPoint? = null
    private var planningFor: TripPlanRequest? = null

    /** Места уже собирались заново из-за отказа в плане: второй такой отказ — ошибка, а не повод ждать. */
    private var reloadedPlaces = false
    private var lastPick: Pair<GeoPoint, String?>? = null

    private val watcher = AreaWatcher(viewModelScope, areas) { key, load ->
        update { it.copy(areas = it.areas + (key to load)) }
        if (load.ready) requestPlan()
    }

    private val hotelPages = PagedLoader(
        scope = viewModelScope,
        pageSize = HOTELS_PAGE,
        fetch = { offset, limit ->
            val area = current.asked?.let { current.areas[it.key]?.area }
            val page = area?.let { areas.hotels(it.id, current.hotelQuery, limit, offset) }
            Page(page?.items.orEmpty(), hasMore = page != null && offset + page.items.size < page.total)
        },
        key = { it.id },
        read = { current.hotels },
        publish = { hotels -> update { it.copy(hotels = hotels) } },
        // Уже показанные отели остаются; следующая попытка — при новой прокрутке.
        onPageError = {},
    )

    init {
        if (current.step == WizardStep.Where) {
            loadCountries()
        } else {
            watcher.watch(current.cities)
            if (current.step >= WizardStep.Fill) loadCategories()
        }
        viewModelScope.launch {
            // Точка, о которой сейчас спрашивает шаг: другая отменяет запрос адреса прежней.
            state.map { it.addressedPoint() }.distinctUntilChanged().collect(::findAddress)
        }
        viewModelScope.launch {
            state.map { WizardSnapshot.of(it, camera) }.distinctUntilChanged().collect { save(it) }
        }
    }

    private fun save(snapshot: WizardSnapshot) {
        saved[SAVED_KEY] = snapshot.encode()
    }

    /** Мастер ушёл с экрана или вернулся: в фоне сервер не опрашивается. */
    fun setVisible(visible: Boolean) {
        // Пока мастер был скрыт, мог наступить другой день.
        if (visible) update { it.onDay(currentDate()) }
        watcher.setVisible(visible)
    }

    // --- Шаги ---

    fun next() {
        update { it.onDay(currentDate()) }
        if (!current.canGoOn) return
        val screen = current.nextScreen
        // Дни по городам расставляются после того, как даты подтверждены.
        if (current.step == WizardStep.When) update { it.copy(datesConfirmed = true, pickingDates = false) }
        when (screen) {
            NextScreen.CityDays, null -> Unit
            is NextScreen.CityStart -> update { it.copy(startCity = it.startCity + 1) }
            is NextScreen.Step -> open(screen.step)
            NextScreen.Save -> saveTrip()
        }
    }

    /** Шаг «Куда?» без города — когда нет связи с сервером. */
    fun skipCities() {
        if (current.step == WizardStep.Where && current.canSkipCities) open(WizardStep.When)
    }

    /** Открывает шаг, до которого дошли вперёд. */
    private fun open(step: WizardStep) {
        if (current.step == WizardStep.Where) {
            clearSearch()
            dismissPick()
            // Места собираются минутами, поэтому загрузка начинается, пока пользователь отвечает дальше.
            watcher.watch(current.cities)
        }
        update {
            it.copy(
                step = step,
                pickingDates = !it.datesConfirmed || !it.datesFit,
                startCity = 0,
                startMode = StartMode.Options,
                viewedHotel = null,
                planError = null,
                waiting = false,
                withoutPlan = false,
            )
        }
        if (step >= WizardStep.Fill && current.categories.value == null) loadCategories()
        requestPlan()
    }

    /** На шаг назад; сначала закрывается то, что открыто поверх шага. */
    fun back() {
        val state = current
        when {
            state.step == WizardStep.Where -> when {
                state.whereStage == WhereStage.Country -> if (state.countryQuery.isNotEmpty()) searchCountry("") else exit()
                state.query.isNotEmpty() -> clearSearch()
                state.pick != null -> dismissPick()
                else -> openCountries()
            }
            state.step == WizardStep.When && state.cities.size > 1 && state.pickingDates &&
                state.datesConfirmed && state.canGoOn -> update { it.copy(pickingDates = false) }
            state.step == WizardStep.Start && state.viewedHotel != null -> closeHotel()
            state.step == WizardStep.Start && state.startMode != StartMode.Options ->
                update { it.copy(startMode = StartMode.Options) }
            state.step == WizardStep.Start && state.startCity > 0 ->
                update { it.copy(startCity = it.startCity - 1) }
            state.saving -> Unit
            else -> {
                planning?.cancel()
                val previous = state.steps[state.steps.indexOf(state.step) - 1]
                update {
                    it.copy(
                        step = previous,
                        // К городам возвращаются с конца: последний вопрос был о последнем из них.
                        startCity = it.cities.lastIndex.coerceAtLeast(0),
                        withoutPlan = false,
                        saveError = null,
                    )
                }
                if (previous == WizardStep.Where) loadCountries()
                requestPlan()
            }
        }
    }

    private fun exit() = update { if (it.started) it.copy(confirmingExit = true) else it.copy(closed = true) }

    fun stay() = update { it.copy(confirmingExit = false) }

    fun leave() = update { it.copy(confirmingExit = false, closed = true) }

    // --- Куда ---

    /** Загружает список стран, если его ещё нет. Без него города ищутся по всему миру. */
    fun loadCountries() {
        if (current.countries.value != null || loadingCountries?.isActive == true) return
        update { it.copy(countries = it.countries.retry()) }
        loadingCountries = launch(onError = { e ->
            // Сервер прежней версии о странах не знает; его ответ пользователю ничего не объяснит.
            val reason = if (e is ApiException && !e.isTemporary()) uiText(Res.string.country_unavailable) else e.toUiText()
            update { it.copy(countries = it.countries.failed(reason)) }
        }) {
            val loaded = destinations.countries().sortedBy { it.name.comparable() }
            update { it.copy(countries = it.countries.ready(loaded)) }
        }
    }

    fun searchCountry(query: String) =
        update { it.copy(countryQuery = limitInput(it.countryQuery, query, MAX_DESTINATION_NAME_LENGTH)) }

    /** Возвращает с карты к списку стран. Добавленные города остаются. */
    fun openCountries() {
        clearSearch()
        dismissPick()
        update { it.copy(whereStage = WhereStage.Country) }
        loadCountries()
    }

    /** Открывает карту на стране [country]; null — весь мир. */
    fun chooseCountry(country: Country?) {
        clearSearch()
        dismissPick()
        camera = if (country != null) MapCamera(country.point, COUNTRY_ZOOM) else START_CAMERA
        update { it.copy(country = country, countryQuery = "", whereStage = WhereStage.Map, focus = null) }
    }

    /** «Отменить выбор» на карте: снова весь мир. Добавленные города остаются. */
    fun resetCountry() {
        chooseCountry(null)
        // Карта уже открыта, и сама к новому началу не вернётся.
        update { it.copy(focus = MapFocus(START_CAMERA.center, START_CAMERA.zoom)) }
    }

    fun search(query: String) {
        val text = limitInput(current.query, query, MAX_DESTINATION_NAME_LENGTH)
        // Прежние подсказки остаются, пока не пришли новые: иначе список мигал бы на каждой букве.
        update { it.copy(query = text, searchError = null, results = if (text.isBlank()) null else it.results) }
        load(text, debounce = true)
    }

    fun retrySearch() {
        update { it.copy(searchError = null, results = null) }
        load(current.query, debounce = false)
    }

    private fun load(text: String, debounce: Boolean) {
        searching?.cancel()
        if (text.isBlank()) return
        searching = launch(onError = { e ->
            update { it.copy(results = null, searchError = e.toUiText(), requestFailed = true) }
        }) {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            val found = destinations.search(text, current.country?.code)
            update { it.copy(results = found, requestFailed = false) }
        }
    }

    fun clearSearch() {
        searching?.cancel()
        update { it.copy(query = "", results = null, searchError = null) }
    }

    /** Город из подсказок поиска. */
    fun pick(city: Destination) {
        resolving?.cancel()
        clearSearch()
        update { it.copy(pick = CityPick.Found(city), focus = MapFocus(city.point)) }
    }

    /**
     * Нажатие на карту.
     *
     * @param label подпись города, на которую нажали; null — нажали мимо подписей
     */
    fun pick(point: GeoPoint, label: String?) {
        lastPick = point to label
        clearSearch()
        resolving?.cancel()
        update { it.copy(pick = CityPick.Loading(point)) }
        resolving = launch(onError = { e ->
            update { it.copy(pick = CityPick.Failed(point, e.toUiText()), requestFailed = true) }
        }) {
            val city = destinations.resolve(point, label)
            update {
                it.copy(
                    pick = if (city != null) {
                        CityPick.Found(city, label.orEmpty().takeUnless { name -> name.equals(city.name, ignoreCase = true) })
                    } else {
                        CityPick.Unnamed(point)
                    },
                    country = it.countryAfter(city),
                    focus = city?.let { MapFocus(it.point) },
                    requestFailed = false,
                )
            }
        }
    }

    fun retryPick() {
        lastPick?.let { (point, label) -> pick(point, label) }
    }

    fun namePoint(name: String) = updateUnnamed {
        it.copy(name = limitInput(it.name, name, MAX_DESTINATION_NAME_LENGTH), error = null)
    }

    fun dismissPick() {
        resolving?.cancel()
        update { it.copy(pick = null) }
    }

    /** Добавляет предложенный город; повторно он не добавляется. */
    fun addPicked() {
        when (val pick = current.pick) {
            is CityPick.Found -> add(pick.city)
            is CityPick.Unnamed -> if (pick.canAdd) {
                updateUnnamed { it.copy(saving = true, error = null) }
                resolving = launch(onError = { e ->
                    update { it.copy(requestFailed = true) }
                    updateUnnamed { it.copy(saving = false, error = e.toUiText()) }
                }) {
                    val city = destinations.resolve(pick.point, pick.name)
                    if (city != null) add(city) else updateUnnamed { it.copy(saving = false) }
                }
            }
            is CityPick.Loading, is CityPick.Failed, null -> Unit
        }
    }

    private fun add(city: Destination) = update {
        it.copy(
            cities = if (it.contains(city) || it.citiesFull) it.cities else it.cities + city,
            pick = null,
            requestFailed = false,
        )
    }

    private fun updateUnnamed(change: (CityPick.Unnamed) -> CityPick.Unnamed) = update { state ->
        val pick = state.pick
        if (pick is CityPick.Unnamed) state.copy(pick = change(pick)) else state
    }

    fun removeCity(key: String) = update { state -> state.copy(cities = state.cities.filter { it.key != key }) }

    /** Меняет город местами с соседом: [offset] −1 — с предыдущим, 1 — со следующим. */
    fun moveCity(key: String, offset: Int) = update { state ->
        val from = state.cities.indexOfFirst { it.key == key }
        val to = from + offset
        if (from < 0 || to !in state.cities.indices) return@update state
        state.copy(cities = state.cities.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun cameraMoved(camera: MapCamera) {
        this.camera = camera
        save(WizardSnapshot.of(current, camera))
    }

    fun mapLoaded(ok: Boolean) = update { it.copy(mapFailed = !ok) }

    fun retryMap() = update { it.copy(mapFailed = false, mapAttempt = it.mapAttempt + 1) }

    fun focusShown() = update { it.copy(focus = null) }

    // --- Когда ---

    fun setDates(start: LocalDate?, end: LocalDate?) = update { it.copy(start = start, end = end) }

    fun editDates() = update { it.copy(pickingDates = true) }

    fun changeDays(index: Int, more: Boolean) = update { state ->
        val days = shiftDay(state.cityDays(), index, more) ?: return@update state
        state.copy(ownDays = state.cities.map { it.key }.zip(days).toMap())
    }

    // --- Откуда ---

    /** Снова просит сервер загрузить места: одного города либо всех, с которыми не вышло. */
    fun retryAreas(city: Destination? = null) {
        val failed = current.cities.filter { current.areas[it.key]?.let { load -> !load.ready && !load.running } ?: true }
        (city?.let(::listOf) ?: failed).forEach(watcher::restart)
    }

    /** «Пока не знаю»: точки старта нет, день начинается с первого места. */
    fun startUndecided() = update { state ->
        val city = state.asked ?: return@update state
        state.copy(starts = state.starts - city.key, undecided = state.undecided + city.key)
    }

    fun pickHotel() {
        update { it.copy(startMode = StartMode.Hotel, hotelQuery = "") }
        hotelPages.reload()
    }

    fun searchHotels(query: String) {
        update { it.copy(hotelQuery = limitInput(it.hotelQuery, query, MAX_HOTEL_QUERY_LENGTH)) }
        hotelPages.reload(debounce = true)
    }

    fun retryHotels() = hotelPages.reload()

    fun moreHotels() = hotelPages.loadMore()

    /** Показывает отель на карте; список под ней остаётся как был. */
    fun viewHotel(hotel: Hotel) = update { it.copy(viewedHotel = hotel) }

    /** Показывает на карте уже выбранный отель: известно о нём только то, что хранит точка старта. */
    fun viewChosenHotel() {
        val chosen = current.chosenHotel ?: return
        viewHotel(Hotel(id = chosen.hotelId.orEmpty(), name = chosen.name.orEmpty(), kind = "", lat = chosen.lat, lon = chosen.lon))
    }

    fun closeHotel() = update { it.copy(viewedHotel = null) }

    fun startFrom(hotel: Hotel) = setStart(TripStart(HOTEL, hotel.name, hotel.lat, hotel.lon, hotel.id))

    /** Открывает карту: над прежней точкой, а если её не было — над центром города. */
    fun pickPoint() = update { state ->
        val city = state.asked ?: return@update state
        val before = state.starts[city.key]?.takeIf { it.kind == POINT }
        state.copy(
            startMode = StartMode.Point,
            startPoint = before?.point ?: city.point,
            startPointName = before?.name.orEmpty(),
        )
    }

    fun movePoint(point: GeoPoint) = update { state ->
        // От изменения размеров карты её центр дрожит на доли метра: точка и адрес остаются прежними.
        if (state.startPoint?.isNear(point) == true) state else state.copy(startPoint = point)
    }

    /**
     * Узнаёт адрес, когда карта остановилась. Без сети, при отказе или со старым сервером адреса
     * просто нет: выбрать точку это не мешает. Занятый сервер спрашивают ещё один раз, в названный им
     * срок, и только если точка на экране та же.
     */
    private fun findAddress(point: GeoPoint?) {
        if (point == addressingFor && addressing?.isActive == true) return
        // Уже выбранная точка дожидается своего адреса, даже когда спрашивают о следующем городе.
        if (current.starts.values.none { it.point == addressingFor }) addressing?.cancel()
        if (point == null || point in current.addresses) return
        addressingFor = point
        addressing = launch(onError = {}) {
            delay(ADDRESS_DELAY_MS)
            val address = try {
                destinations.address(point)
            } catch (e: ApiException) {
                // Долгий срок означает, что адресов сейчас нет вовсе.
                delay((e.retryAfterS?.takeIf { it <= MAX_ADDRESS_RETRY_S } ?: throw e) * 1000L)
                if (current.addressedPoint() != point) throw e
                destinations.address(point)
            }
            update { it.copy(addresses = it.addresses + (point to address)) }
        }
    }

    fun nameStartPoint(name: String) =
        update { it.copy(startPointName = limitInput(it.startPointName, name, MAX_START_NAME_LENGTH)) }

    fun startFromPoint() {
        val point = current.startPoint ?: return
        val name = current.startPointName.trim().ifEmpty { null }
        val place = point.normalized()
        setStart(TripStart(POINT, name, place.lat, place.lon))
    }

    private fun setStart(start: TripStart) = update { state ->
        val city = state.asked ?: return@update state
        state.copy(
            starts = state.starts + (city.key to start),
            undecided = state.undecided - city.key,
            startMode = StartMode.Options,
            viewedHotel = null,
        )
    }

    // --- Чем наполнить ---

    fun chooseFill(fill: TripFill) = update { it.copy(fill = fill) }

    fun loadCategories() {
        update { it.copy(categories = it.categories.retry()) }
        launch(onError = { e -> update { it.copy(categories = it.categories.failed(e.toUiText())) } }) {
            val loaded = catalog.categories()
            // Категорию из профиля могли убрать из каталога — искать по ней нечего.
            val known = loaded.map { it.slug }.toSet()
            update { it.copy(categories = it.categories.ready(loaded), interests = it.interests intersect known) }
            requestPlan()
        }
    }

    fun toggleInterest(slug: String) = update {
        it.copy(interests = if (slug in it.interests) it.interests - slug else it.interests + slug)
    }

    fun setProfile(profile: TravelProfile) = update { it.copy(profile = profile, profileChosen = true) }

    fun setPace(pace: Pace) = update { it.copy(pace = pace) }

    // --- План ---

    /** Подбирает план, когда пользователь дошёл до него, места загружены, а такого плана ещё нет. */
    private fun requestPlan() {
        // Пересчёт ради важного места относится к плану на экране: без него ответ уже не нужен.
        if (current.change != null && (current.step != WizardStep.Plan || current.plan == null)) {
            changing?.cancel()
            update { it.copy(change = null) }
        }
        val request = current.takeIf { it.step == WizardStep.Plan }?.planRequest()
        if (request != null && request == planningFor && planning?.isActive == true) return
        planning?.cancel()
        if (request == null || current.plan != null) return
        planningFor = request
        update { it.copy(planError = null) }
        planning = launch(onError = ::planFailed) {
            val plan = areas.plan(request)
            reloadedPlaces = false
            update { it.withPlan(PlanSuggestion(request, plan)) }
        }
    }

    private fun planFailed(e: Throwable) {
        planningFor = null
        // 409 — места ещё не загружены, 404 — сервер не помнит саму загрузку.
        val status = (e as? ApiException)?.status
        val lostPlaces = status == HttpStatusCode.Conflict.value || status == HttpStatusCode.NotFound.value
        if (lostPlaces && !reloadedPlaces) {
            // Загруженных мест на сервере больше нет: собираем их снова, план подберётся следом.
            reloadedPlaces = true
            current.cities.forEach(watcher::restart)
        } else {
            update { it.copy(planError = e.planProblem()) }
        }
    }

    private fun Throwable.planProblem(): UiText = when ((this as? ApiException)?.status) {
        HttpStatusCode.Conflict.value, HttpStatusCode.NotFound.value -> uiText(Res.string.area_error_request)
        // Подборов сразу слишком много: очередь на сервере проходит за секунды.
        HttpStatusCode.ServiceUnavailable.value -> uiText(Res.string.plan_error_busy)
        else -> toUiText()
    }

    fun retryPlan() {
        update { it.copy(planError = null) }
        requestPlan()
    }

    /** Добавляет важное место в план. */
    fun include(cityIndex: Int, place: Place) {
        val key = current.cities.getOrNull(cityIndex)?.key ?: return
        if (current.includedFull) return
        val added = current.included[key].orEmpty().filter { it.id != place.id } + IncludedPlace(place.id, place.name)
        changePlan(place.id, current.included + (key to added), adding = true)
    }

    /** Отменяет добавление важного места. */
    fun exclude(placeId: String) =
        changePlan(placeId, current.included.mapValues { (_, places) -> places.filter { it.id != placeId } }, adding = false)

    /**
     * Пересчитывает план с другим набором важных мест. Набор и план меняются вместе и только при
     * удаче, поэтому неудача ничего не портит.
     */
    private fun changePlan(placeId: String, included: Map<String, List<IncludedPlace>>, adding: Boolean) {
        val state = current
        if (state.plan == null) return
        val request = state.copy(included = included).planRequest() ?: return
        changing?.cancel()
        update { it.copy(change = PlaceChange(placeId)) }
        changing = launch(onError = { e -> update { it.copy(change = PlaceChange(placeId, e.planProblem())) } }) {
            val plan = areas.plan(request)
            update {
                if (adding && placeId in plan.unplacedPlaceIds) {
                    return@update it.copy(
                        suggestion = it.suggestion?.let { old -> old.copy(refused = old.refused + placeId) },
                        change = null,
                    )
                }
                // Убранное пользователем не возвращается, даже если новый план поставил его в другой день.
                val before = it.removedNow.associateBy(::stopPlace)
                val gone = if (adding) before - placeId else before + (placeId to stopKey(0, placeId))
                val days = plan.days.flatMap { day -> day.stops.map { stop -> stop.place.id to stopKey(day.dayIndex, stop.place.id) } }.toMap()
                // С ещё одним местом свободного времени не прибавилось, а без убранного могло прибавиться.
                it.withPlan(PlanSuggestion(request, plan, if (adding) it.suggestion?.refused.orEmpty() else emptySet())).copy(
                    included = included,
                    removed = gone.map { (id, key) -> days[id] ?: key }.toSet(),
                    removedFrom = request,
                    change = null,
                )
            }
        }
    }

    fun waitForPlaces() = update { it.copy(waiting = true) }

    fun saveWithoutPlan() {
        changing?.cancel()
        update { it.copy(step = WizardStep.Name, withoutPlan = true, change = null) }
    }

    fun removeStop(dayIndex: Int, placeId: String) {
        // Место добавляли сами: вместе с ним отменяется и добавление.
        if (current.included.values.any { places -> places.any { it.id == placeId } }) return exclude(placeId)
        update { it.copy(removed = it.removedNow + stopKey(dayIndex, placeId), removedFrom = it.suggestion?.request) }
    }

    /** Меняет время посещения; следующие места этого дня сдвигаются. */
    fun setDuration(dayIndex: Int, placeId: String, minutes: Int) = update {
        it.copy(
            durations = it.durationsNow + (stopKey(dayIndex, placeId) to minutes),
            durationsFrom = it.suggestion?.request,
        )
    }

    // --- Сохранение ---

    fun setTitle(title: String) = update { it.copy(ownTitle = limitInput(it.title, title, MAX_TRIP_TITLE_LENGTH)) }

    private fun saveTrip() {
        val state = current
        val start = state.start ?: return
        val filled = state.fill == TripFill.Auto && !state.withoutPlan
        // План перестал подходить к выбору: вместо чужих мест или пустых дней он подбирается заново.
        if (filled && state.plan == null) return open(WizardStep.Plan)
        update { it.copy(saving = true, saveError = null) }
        launch(onError = { e -> update { it.copy(saving = false, saveError = e.toUiText()) } }) {
            val id = trips.createTrip(
                title = state.title,
                description = null,
                startDate = start,
                endDate = state.lastDay ?: start,
                destinations = state.destinations(),
                planned = if (filled) state.plannedDays.flatMap { it.items() } else emptyList(),
                travelProfile = state.tripProfile,
            )
            update { it.copy(createdTripId = id) }
        }
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 300L

        /** Сколько карта должна стоять на месте, прежде чем спрашивать адрес. */
        const val ADDRESS_DELAY_MS = 700L
        private const val MAX_ADDRESS_RETRY_S = 60

        /** Нейтральное начало: вся Европа с соседями, без привязки к городу каталога. */
        private val START_CAMERA = MapCamera(GeoPoint(48.0, 22.0), 3.0)

        /** Размеров страны сервер не сообщает: на этом масштабе видна небольшая целиком и крупные города большой. */
        private const val COUNTRY_ZOOM = 4.0

        internal const val SAVED_KEY = "wizard"
        private const val HOTELS_PAGE = 50

        // Предел сервера для запроса отелей.
        private const val MAX_HOTEL_QUERY_LENGTH = 200

        /** Виды точки старта — [TripStart.kind]. */
        const val HOTEL = "hotel"
        const val POINT = "point"
    }
}
