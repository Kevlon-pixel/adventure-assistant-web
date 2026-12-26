package com.tripplanner.data

import com.tripplanner.model.GeoPoint
import com.tripplanner.model.TripDestination
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.round
import kotlin.math.tan
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable

/** Глубже этого масштаба у карты отдельных тайлов нет: дальше она увеличивает те же данные. */
const val OFFLINE_MAX_ZOOM = 14

// Грубее этого масштаба карту не сохраняем: на ней уже не различить улицы.
private const val OFFLINE_MIN_DETAIL_ZOOM = 6

/** Самый грубый масштаб, на который рассчитывается карта города: на ней ещё есть улицы. */
const val OFFLINE_USEFUL_ZOOM = 12

/**
 * С какого масштаба начинается загрузка. По следующему, [OFFLINE_USEFUL_ZOOM], уже видно, сколько
 * весят подробные тайлы здесь: по всем сразу судить нельзя, обзорные тяжелее в десятки раз.
 * Грубее карту не сохраняем; такой она остаётся, только если большее не помещается в предел.
 */
const val OFFLINE_FIRST_ZOOM = OFFLINE_USEFUL_ZOOM - 1

/**
 * Сколько тайлов можно сохранить для одной поездки, на все её участки вместе. Город целиком
 * укладывается в пару сотен; предел нужен для поездок по целой области, чтобы карта не заняла
 * сотни мегабайт.
 */
const val OFFLINE_TILE_BUDGET = 2500

/**
 * Сколько можно скачать для карты одной поездки. Условия сервера тайлов — не больше 50 МБ за
 * загрузку; запас нужен потому, что о весе узнаём, когда следующие два десятка тайлов уже в пути,
 * а в центре большого города каждый весит до 400 КБ. Ещё несколько мегабайт в это же время берёт
 * карта на экране.
 */
const val OFFLINE_BYTE_BUDGET = 36L * 1024 * 1024

/**
 * То же для первой ступени: без неё карты нет вовсе, поэтому ей отдана часть запаса. Так
 * помещаются обзорные тайлы десятка далёких городов; подробнее такая карта уже не становится.
 */
const val OFFLINE_FIRST_BYTE_BUDGET = 40L * 1024 * 1024

// Вес тайла там, где ещё ничего не скачано: такие участки стоят вокруг мест, то есть в городах.
private const val CITY_TILE_BYTES = 100L * 1024

// Самый малый вес обзорных тайлов по масштабам от нулевого, КБ: измерен на десяти столицах мира.
// Подробнее тайлы за городом бывают почти пустыми, заранее о них ничего не сказать.
private val OVERVIEW_TILE_KB = listOf(48, 255, 720, 235, 150, 180, 180, 80, 60)

// Места ближе этого друг к другу — заведомо один участок.
private const val SAME_BLOCK_KM = 1.0

// Места ближе этого друг к другу — один город: с полями их окрестности смыкаются.
private const val TOWN_GAP_KM = 5.0

// Дальше этого участки не объединяются, даже если бюджет позволяет: между ними только дорога.
private const val MAX_GAP_KM = 200.0

// Окрестность города, где места ещё не выбраны: расстояние от центра до края участка.
private const val MIN_CITY_KM = 3.0
private const val MAX_CITY_KM = 8.0

private const val KM_PER_DEGREE = 111.32

// Координаты сравниваются с допуском в несколько метров: движок карты хранит их по-своему.
private const val SAME_PLACE_DEG = 1e-4

// Поля вокруг точек поездки: доля размаха, но не меньше пары километров.
private const val MARGIN_SHARE = 0.2
private const val MIN_MARGIN_DEG = 0.02

// Дальше этих широт проекция карты не определена.
private const val MAX_LAT = 85.0

/** Прямоугольный участок карты, в градусах. */
@Serializable
data class MapArea(val west: Double, val south: Double, val east: Double, val north: Double) {
    fun contains(other: MapArea): Boolean =
        other.west >= west && other.south >= south && other.east <= east && other.north <= north
}

/** Участок в записи сервера: «запад,юг,восток,север», градусы с шестью знаками после точки. */
fun MapArea.toBbox(): String = listOf(west, south, east, north).joinToString(",", transform = ::degrees)

// Число собирается вручную: обычное преобразование для малых значений даёт запись вида «1.0E-5».
private fun degrees(value: Double): String {
    val scaled = kotlin.math.round(kotlin.math.abs(value) * 1_000_000).toLong()
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    return "$sign${scaled / 1_000_000}.${(scaled % 1_000_000).toString().padStart(6, '0')}"
}

/** Наименьший участок, вмещающий все точки, либо null, если точек нет. */
fun boundsOf(points: List<GeoPoint>): MapArea? {
    if (points.isEmpty()) return null
    return MapArea(
        west = points.minOf { it.lon },
        south = points.minOf { it.lat },
        east = points.maxOf { it.lon },
        north = points.maxOf { it.lat },
    )
}

/** Участок с полями: карта нужна не только в самих точках, но и по дороге между ними. */
fun MapArea.withMargin(): MapArea = widened().run { copy(west = max(west, -180.0), east = east.coerceAtMost(180.0)) }

/** То же, что [withMargin], но у 180-го меридиана участок не обрезается, а выходит за него. */
private fun MapArea.widened(): MapArea {
    val latMargin = max((north - south) * MARGIN_SHARE, MIN_MARGIN_DEG)
    // Градус долготы короче градуса широты; чтобы поля были одинаковы на местности,
    // по долготе их берём шире.
    val middle = ((north + south) / 2).coerceIn(-MAX_LAT, MAX_LAT)
    val lonMargin = max((east - west) * MARGIN_SHARE, MIN_MARGIN_DEG / cos(middle * PI / 180))
    return MapArea(
        west = west - lonMargin,
        south = (south - latMargin).coerceAtLeast(-MAX_LAT),
        east = east + lonMargin,
        north = (north + latMargin).coerceAtMost(MAX_LAT),
    )
}

/** Сколько тайлов покрывает участок на одном масштабе. */
fun tileCount(area: MapArea, zoom: Int): Long =
    columnsOf(area, zoom).run { last - first + 1 } * rowsOf(area, zoom).run { last - first + 1 }

private fun tilesOf(area: MapArea, zoom: Int): List<Pair<Long, Long>> =
    columnsOf(area, zoom).flatMap { column -> rowsOf(area, zoom).map { row -> column to row } }

private fun columnsOf(area: MapArea, zoom: Int): LongRange {
    val side = 1L shl zoom
    fun column(lon: Double): Long = floor((lon + 180) / 360 * side).toLong().coerceIn(0, side - 1)
    return column(area.west)..column(area.east)
}

private fun rowsOf(area: MapArea, zoom: Int): LongRange {
    val side = 1L shl zoom
    fun row(lat: Double): Long {
        val radians = lat.coerceIn(-MAX_LAT, MAX_LAT) * PI / 180
        val y = (1 - ln(tan(radians) + 1 / cos(radians)) / PI) / 2
        return floor(y * side).toLong().coerceIn(0, side - 1)
    }
    return row(area.north)..row(area.south)
}

/** Сколько тайлов покрывает участок на всех масштабах от нулевого до [maxZoom]. */
fun pyramidTileCount(area: MapArea, maxZoom: Int): Long = (0..maxZoom).sumOf { tileCount(area, it) }

/** Самый подробный масштаб, при котором участок укладывается в [OFFLINE_TILE_BUDGET]. */
fun offlineMaxZoom(area: MapArea): Int =
    (OFFLINE_MAX_ZOOM downTo OFFLINE_MIN_DETAIL_ZOOM)
        .firstOrNull { pyramidTileCount(area, it) <= OFFLINE_TILE_BUDGET }
        ?: OFFLINE_MIN_DETAIL_ZOOM

/**
 * Участок сохраняемой карты.
 *
 * @property maxZoom самый подробный масштаб, в котором он сохраняется
 * @property minZoom самый грубый; не ноль — грубые масштабы здесь уже есть у других участков
 * @property isDetail участок лежит внутри другого и добавляет только те масштабы, которых у того
 *   нет. Если у того есть все, [minZoom] больше [maxZoom] и скачивать нечего
 */
@Serializable
data class OfflineArea(val bounds: MapArea, val maxZoom: Int, val minZoom: Int = 0, val isDetail: Boolean = false) {
    val tiles: Long get() = (minZoom..maxZoom).sumOf { tileCount(bounds, it) }
}

/**
 * Что должно быть на карте поездки без сети: каждое место, каждая точка старта и окрестности
 * городов, где мест ещё нет. Точка — участок нулевого размера.
 */
fun offlineNeeds(places: List<GeoPoint>, starts: List<GeoPoint>, cities: List<TripDestination>): List<MapArea> {
    val placeAreas = places.map(::pointArea)
    val empty = cities.filter { city ->
        val center = pointArea(GeoPoint(city.lat, city.lon))
        placeAreas.none { distanceKm(it, center) <= max(city.radiusKm, MIN_CITY_KM) }
    }
    return (empty.map(::cityArea) + starts.map(::pointArea) + placeAreas).distinct()
}

/**
 * Делит карту поездки на участки. Места одной области остаются в общем прямоугольнике, пока он
 * укладывается в бюджет: тогда на карте есть и дорога между ними. Порознь — далёкие места и
 * области, которые целиком в бюджет не помещаются. Если в участке несколько городов, вокруг
 * каждого ещё один, на случай, когда весь участок подробным не выйдет.
 *
 * @return null — карта заведомо не укладывается в предел ни при каком делении
 */
fun planOfflineAreas(needs: List<MapArea>): List<OfflineArea>? {
    if (needs.isEmpty()) return emptyList()
    var plan = mergeWithoutLoss(groupNearby(needs, SAME_BLOCK_KM).map(::blockOf))
    for (region in groupNearby(needs, MAX_GAP_KM)) plan = withWholeRegion(plan, region)
    if (!plan.fits) return null
    val areas = withoutRepeatedOverview(plan.areas()) ?: return null
    return areas + townsInside(plan, needs)
}

/** Сохранено ли всё, что нужно поездке, и не слишком ли грубо. */
fun List<OfflineArea>.cover(needs: List<MapArea>): Boolean {
    val useful = filter { it.maxZoom >= OFFLINE_FIRST_ZOOM }.map { it.bounds.grownBy(SAME_PLACE_DEG) }
    return needs.flatMap { it.splitAtAntimeridian() }.all { need -> useful.any { it.contains(need) } }
}

/**
 * Следующая ступень загрузки: участки становятся на масштаб подробнее, если это, судя по уже
 * скачанному, укладывается в предел. Цена берётся с запасом: в центре города подробный тайл
 * бывает втрое тяжелее предыдущего. Первыми — самые дешёвые; область с несколькими городами
 * растёт, только если после неё хватит на полную подробность городов. До [OFFLINE_USEFUL_ZOOM]
 * участки растут в любом случае: по весу обзорных тайлов цену следующих не узнать.
 *
 * @param goal желаемые масштабы
 * @param tileBytes сколько весит тайл последнего скачанного масштаба, по участкам; null — в участке
 *   ещё ничего не скачано
 * @param left сколько ещё можно скачать
 */
fun List<OfflineArea>.nextStep(goal: List<Int>, tileBytes: List<Long?>, left: Long): List<OfflineArea> {
    val next = toMutableList()
    var rest = left
    // Для подробностей — участки, внутри которых они лежат.
    val outer = map { area ->
        indices.filter { area.isDetail && !this[it].isDetail && this[it].bounds.containsCenterOf(area.bounds) }
    }
    val regions = outer.flatten().toSet()

    fun price(i: Int, zoom: Int) = tileCount(this[i].bounds, zoom) * (tileBytes[i] ?: CITY_TILE_BYTES)
    // Что в этом месте уже есть у участка снаружи, скачивать второй раз незачем.
    fun outerZoom(i: Int) = outer[i].maxOfOrNull { next[it].maxZoom } ?: 0
    fun townsNeed() = (indices - regions).sumOf { i ->
        (maxOf(next[i].maxZoom, outerZoom(i)) + 1..goal[i]).sumOf { price(i, it) }
    }

    /** @param reserve сколько после этого должно остаться */
    fun grow(i: Int, reserve: () -> Long) {
        val before = next[i]
        val zoom = before.maxZoom + 1
        val isFree = zoom <= maxOf(OFFLINE_USEFUL_ZOOM, outerZoom(i)) || (!before.isDetail && zoom < before.minZoom)
        val cost = if (isFree) 0 else price(i, zoom) * 3 / 2
        next[i] = before.copy(maxZoom = zoom)
        if (cost > 0 && cost + reserve() > rest) next[i] = before else rest -= cost
    }

    val growing = indices.filter { this[it].maxZoom < goal[it] }.sortedBy { price(it, this[it].maxZoom + 1) }
    growing.filter { it in regions }.forEach { i -> grow(i, ::townsNeed) }
    growing.filter { it !in regions }.forEach { i -> grow(i) { 0 } }
    return next.mapIndexed { i, area -> if (area.isDetail) area.copy(minZoom = outerZoom(i) + 1) else area }
}

private fun pointArea(point: GeoPoint): MapArea {
    val lat = point.lat.coerceIn(-MAX_LAT, MAX_LAT)
    return MapArea(west = point.lon, south = lat, east = point.lon, north = lat)
}

private fun cityArea(city: TripDestination): MapArea {
    val lat = city.lat.coerceIn(-MAX_LAT, MAX_LAT)
    val latHalf = city.radiusKm.coerceIn(MIN_CITY_KM, MAX_CITY_KM) / KM_PER_DEGREE
    val lonHalf = latHalf / cos(lat * PI / 180)
    return MapArea(
        west = city.lon - lonHalf,
        south = (lat - latHalf).coerceAtLeast(-MAX_LAT),
        east = city.lon + lonHalf,
        north = (lat + latHalf).coerceAtMost(MAX_LAT),
    )
}

/** Расстояние между краями участков; у пересекающихся — ноль. Для близких участков точное, для далёких — грубое. */
private fun distanceKm(a: MapArea, b: MapArea): Double {
    val latGap = max(0.0, max(a.south, b.south) - minOf(a.north, b.north))
    // Через 180-й меридиан может оказаться ближе.
    val centers = abs((a.west + a.east) / 2 - (b.west + b.east) / 2) % 360
    val lonGap = max(0.0, minOf(centers, 360 - centers) - (a.east - a.west + b.east - b.west) / 2)
    val middle = (a.south + a.north + b.south + b.north) / 4
    return hypot(latGap, lonGap * cos(middle * PI / 180)) * KM_PER_DEGREE
}

/** Группы, внутри которых от участка к участку можно дойти шагами не длиннее [linkKm]. */
private fun groupNearby(areas: List<MapArea>, linkKm: Double): List<List<MapArea>> {
    val left = areas.toMutableList()
    val groups = mutableListOf<List<MapArea>>()
    while (left.isNotEmpty()) {
        val group = mutableListOf(left.removeAt(0))
        var next = 0
        while (next < group.size) {
            val near = left.filter { distanceKm(group[next], it) <= linkKm }
            left -= near.toSet()
            group += near
            next++
        }
        groups += group
    }
    return groups
}

/**
 * Будущий участок карты.
 *
 * @property points прямоугольник вокруг точек, без полей
 * @property cities окрестности городов: они уже с запасом, полей им не нужно
 */
private class Block(val points: MapArea?, val cities: MapArea?) {
    val core = checkNotNull(union(listOfNotNull(points, cities)))

    /** По обе стороны 180-го меридиана прямоугольников два. */
    val areas = checkNotNull(union(listOfNotNull(points?.widened(), cities))).splitAtAntimeridian()

    /** Первым — все масштабы до [OFFLINE_USEFUL_ZOOM] вместе, дальше — цена каждого следующего. */
    val tiles = List(OFFLINE_MAX_ZOOM - OFFLINE_USEFUL_ZOOM + 1) { step ->
        areas.sumOf { if (step == 0) pyramidTileCount(it, OFFLINE_USEFUL_ZOOM) else tileCount(it, OFFLINE_USEFUL_ZOOM + step) }
    }

    // Сдвиг на целый оборот может дать погрешность в последнем знаке.
    fun holds(need: MapArea): Boolean = core.grownBy(SAME_PLACE_DEG).contains(need.alignedTo(core))
}

private fun blockOf(needs: List<MapArea>): Block {
    val first = needs.first()
    val (points, cities) = needs.map { it.alignedTo(first) }.partition { it.west == it.east }
    return Block(union(points), union(cities))
}

private fun merge(a: Block, b: Block): Block {
    fun join(own: MapArea?, other: MapArea?) = union(listOfNotNull(own, other?.shifted(b.core.shiftTo(a.core))))
    return Block(join(a.points, b.points), join(a.cities, b.cities))
}

/**
 * Раскладка карты по участкам.
 *
 * @property zooms масштаб каждого из [blocks]; null — в бюджет тайлов они не укладываются
 */
private class Plan(val blocks: List<Block>, val zooms: List<Int>?) {
    val fits: Boolean get() = zooms != null

    fun zoomOf(block: Block): Int = zooms?.get(blocks.indexOf(block)) ?: 0

    fun areas(): List<OfflineArea> = blocks.flatMap { block -> block.areas.map { OfflineArea(it, zoomOf(block)) } }
}

/** Объединяет ближайшие участки, пока ни один от этого не теряет в подробности. */
private fun mergeWithoutLoss(start: List<Block>): Plan {
    class Pair(val a: Block, val b: Block, val km: Double)

    var plan = Plan(start, shareBudget(start))
    fun pairs(block: Block, others: List<Block>) =
        others.map { Pair(block, it, distanceKm(block.core, it.core)) }.filter { it.km <= MAX_GAP_KM }

    // Ближайшие — в конце: оттуда их дешевле брать.
    val queue = start.flatMapIndexed { i, block -> pairs(block, start.drop(i + 1)) }
        .sortedByDescending { it.km }.toMutableList()
    while (queue.isNotEmpty()) {
        val pair = queue.removeAt(queue.lastIndex)
        if (pair.a !in plan.blocks || pair.b !in plan.blocks) continue
        val merged = merge(pair.a, pair.b)
        if (merged.tiles[0] > OFFLINE_TILE_BUDGET) continue
        val rest = plan.blocks - pair.a - pair.b
        val candidate = Plan(rest + merged, shareBudget(rest + merged))
        val accepted = if (plan.fits) {
            candidate.zoomOf(merged) >= max(plan.zoomOf(pair.a), plan.zoomOf(pair.b)) &&
                rest.all { candidate.zoomOf(it) >= plan.zoomOf(it) }
        } else {
            // Врозь карта не помещается вовсе: годится любое объединение, от которого она меньше.
            merged.tiles[0] <= pair.a.tiles[0] + pair.b.tiles[0]
        }
        if (!accepted) continue
        queue += pairs(merged, rest)
        queue.sortByDescending { it.km }
        plan = candidate
    }
    return plan
}

/**
 * Берёт область [region] целиком вместо отдельных участков внутри неё. Если область не помещается
 * или отнимает подробность у других, раскладка остаётся прежней.
 */
private fun withWholeRegion(plan: Plan, region: List<MapArea>): Plan {
    val whole = blockOf(region)
    // Участок, который выходит за область, держит и чужие места: его не трогаем.
    val parts = plan.blocks.filter { whole.holds(it.core) }
    if (parts.size < 2 || whole.tiles[0] > OFFLINE_TILE_BUDGET) return plan
    val rest = plan.blocks - parts.toSet()
    val candidate = Plan(rest + whole, shareBudget(rest + whole))
    val takesDetail = rest.any { candidate.zoomOf(it) < plan.zoomOf(it) }
    return if (candidate.fits && !takesDetail) candidate else plan
}

/**
 * Окрестности городов внутри участков, где городов несколько. Подробность им — в пределах
 * оставшегося бюджета, но не меньше, чем у самого участка: он может до неё и не дорасти.
 */
private fun townsInside(plan: Plan, needs: List<MapArea>): List<OfflineArea> {
    var left = OFFLINE_TILE_BUDGET - plan.areas().sumOf { it.tiles }
    val details = mutableListOf<OfflineArea>()
    for ((block, inside) in needs.groupBy { need -> plan.blocks.first { it.holds(need) } }) {
        val towns = groupNearby(inside, TOWN_GAP_KM).map(::blockOf)
        if (towns.size < 2) continue
        val zoom = plan.zoomOf(block)
        for (town in towns.sortedBy { it.tiles.last() }) {
            val detail = (OFFLINE_MAX_ZOOM downTo zoom).firstNotNullOf { detailed ->
                town.areas.map { OfflineArea(it, maxZoom = detailed, minZoom = zoom + 1, isDetail = true) }
                    .takeIf { areas -> areas.sumOf { it.tiles } <= left }
            }
            if (detail.first().maxZoom == OFFLINE_USEFUL_ZOOM) continue
            left -= detail.sumOf { it.tiles }
            details += detail
        }
    }
    return details
}

/**
 * Обзорные тайлы у далёких городов общие, а движок засчитывает их каждому участку заново, поэтому
 * участок начинается с масштаба, на котором у него есть что-то своё.
 *
 * @return null — одни обзорные тайлы заведомо тяжелее предела
 */
private fun withoutRepeatedOverview(areas: List<OfflineArea>): List<OfflineArea>? {
    val seen = List(OFFLINE_FIRST_ZOOM + 1) { mutableSetOf<Pair<Long, Long>>() }
    val trimmed = areas.map { area ->
        val own = seen.indices.firstOrNull { !seen[it].containsAll(tilesOf(area.bounds, it)) } ?: OFFLINE_FIRST_ZOOM
        for (zoom in seen.indices) seen[zoom] += tilesOf(area.bounds, zoom)
        area.copy(minZoom = own)
    }
    val weight = OVERVIEW_TILE_KB.withIndex().sumOf { (zoom, kilobytes) -> seen[zoom].size * kilobytes } * 1024L
    return trimmed.takeIf { weight <= OFFLINE_FIRST_BYTE_BUDGET }
}

/** На сколько градусов сдвинуть участок, чтобы он оказался рядом с [other], а не через весь мир от него. */
private fun MapArea.shiftTo(other: MapArea): Double = -round((west - other.west) / 360) * 360

private fun MapArea.shifted(degrees: Double) = copy(west = west + degrees, east = east + degrees)

private fun MapArea.alignedTo(other: MapArea) = shifted(shiftTo(other))

private fun union(areas: List<MapArea>): MapArea? {
    if (areas.isEmpty()) return null
    return MapArea(areas.minOf { it.west }, areas.minOf { it.south }, areas.maxOf { it.east }, areas.maxOf { it.north })
}

private fun MapArea.splitAtAntimeridian(): List<MapArea> = when {
    east - west >= 360 -> listOf(copy(west = -180.0, east = 180.0))
    west < -180 -> listOf(copy(west = west + 360, east = 180.0), copy(west = -180.0))
    east > 180 -> listOf(copy(east = 180.0), copy(west = -180.0, east = east - 360))
    else -> listOf(this)
}

private fun MapArea.containsCenterOf(other: MapArea): Boolean =
    (other.west + other.east) / 2 in west..east && (other.south + other.north) / 2 in south..north

private fun MapArea.grownBy(degrees: Double) =
    MapArea(west - degrees, south - degrees, east + degrees, north + degrees)

/**
 * Масштабы участков. Сначала каждый получает [OFFLINE_USEFUL_ZOOM], затем подробность растёт по
 * масштабу за раз, начиная с самых дешёвых участков, — большой не отбирает её у малых.
 *
 * @return null — в бюджет не укладываются и самые грубые
 */
private fun shareBudget(blocks: List<Block>): List<Int>? {
    var left = OFFLINE_TILE_BUDGET - blocks.sumOf { it.tiles[0] }
    if (left < 0) return null
    val steps = IntArray(blocks.size)
    for (step in 1..OFFLINE_MAX_ZOOM - OFFLINE_USEFUL_ZOOM) {
        for (i in blocks.indices.sortedBy { blocks[it].tiles[step] }) {
            // Участок, которому не хватило на прошлый масштаб, следующего не получает.
            if (steps[i] == step - 1 && blocks[i].tiles[step] <= left) {
                steps[i] = step
                left -= blocks[i].tiles[step]
            }
        }
    }
    return steps.map { OFFLINE_USEFUL_ZOOM + it }
}

/** Доля скачанного, от 0 до 1. */
fun downloadFraction(completed: Long, required: Long): Float =
    if (required <= 0) 0f else (completed.toFloat() / required).coerceIn(0f, 1f)

/**
 * Что известно о сохранённой карте поездки.
 *
 * @property style вид, в котором карту нужно показывать: в другом без сети она не нарисуется.
 *   Пока скачивается новая карта, это вид прежней; null — сохранённой карты нет
 * @property hasPrevious на устройстве ещё лежит прежняя карта поездки: новая её не заменила
 */
sealed interface OfflineMapState {
    val style: MapStyle? get() = null
    val hasPrevious: Boolean get() = false

    /** Хранилище ещё открывается либо недоступно — показывать нечего. */
    data object Unknown : OfflineMapState

    data object NotSaved : OfflineMapState

    data class Downloading(
        val fraction: Float,
        override val style: MapStyle? = null,
        override val hasPrevious: Boolean = false,
    ) : OfflineMapState

    /** Загрузка начата, но не идёт: приложение закрывали раньше, чем она закончилась. */
    data class Paused(
        val fraction: Float,
        override val style: MapStyle? = null,
        override val hasPrevious: Boolean = false,
    ) : OfflineMapState

    /** @property areas сохранённые участки: по ним видно, вмещают ли они поездку после правок */
    data class Saved(val bytes: Long, val areas: List<OfflineArea>, override val style: MapStyle? = null) :
        OfflineMapState

    data class Failed(override val style: MapStyle? = null, override val hasPrevious: Boolean = false) : OfflineMapState
}

/** Карта поездки с полезной подробностью не укладывается в предел загрузки. */
class OfflineMapTooLargeException : Exception("Offline map exceeds the download limit")

/**
 * Карты поездок, сохранённые для работы без сети. Слой данных знает только это
 * описание; хранит карты движок карты — см. `map/MapLibreOfflineMaps.kt`.
 */
interface OfflineMaps {
    fun observe(tripId: String): Flow<OfflineMapState>

    /** Скачивает участок для поездки в заданном виде. Если карта поездки уже была сохранена, заменяет её. */
    suspend fun download(tripId: String, area: MapArea, style: MapStyle)

    /**
     * То же для карты из нескольких участков: для пользователя это одна карта. Ждёт конца загрузки.
     * Если карта окажется тяжелее ожидаемого, часть участков сохранится грубее. Прежняя карта
     * поездки остаётся, пока не готова новая.
     *
     * @throws OfflineMapTooLargeException карта тяжелее [OFFLINE_FIRST_BYTE_BUDGET] даже в самом грубом
     *   виде; скачанное стёрто
     */
    suspend fun download(tripId: String, areas: List<OfflineArea>, style: MapStyle) =
        areas.forEach { download(tripId, it.bounds, style) }

    /** Продолжает загрузку, прерванную закрытием приложения или сбоем сети: докачивает недостающие участки. */
    suspend fun resume(tripId: String)

    /** true — карту не удалось скачать из-за веса, а пользователю об этом ещё не сказали. */
    fun refused(tripId: String): Flow<Boolean> = flowOf(false)

    /** Причина отказа показана: повторять её не нужно. */
    fun refusalShown(tripId: String) = Unit

    /**
     * Отменяет незаконченную загрузку и стирает скачанное ею. Прежняя карта остаётся; карта,
     * которая успела скачаться, — тоже.
     */
    suspend fun cancelDownload(tripId: String) = remove(tripId)

    suspend fun remove(tripId: String)

    /** Стирает карты поездок, которых на устройстве больше нет. */
    suspend fun retainOnly(tripIds: Set<String>)
}
