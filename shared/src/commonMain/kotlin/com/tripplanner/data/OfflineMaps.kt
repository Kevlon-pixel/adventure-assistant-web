package com.tripplanner.data

import com.tripplanner.model.GeoPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.tan
import kotlinx.coroutines.flow.Flow

/** Глубже этого масштаба у карты отдельных тайлов нет: дальше она увеличивает те же данные. */
const val OFFLINE_MAX_ZOOM = 14

// Грубее этого масштаба карту не сохраняем: на ней уже не различить улицы.
private const val OFFLINE_MIN_DETAIL_ZOOM = 6

/**
 * Сколько тайлов можно сохранить для одной поездки. Город целиком укладывается в пару сотен;
 * предел нужен для поездок по целой области, чтобы карта не заняла сотни мегабайт.
 */
const val OFFLINE_TILE_BUDGET = 2500

// Поля вокруг точек поездки: доля размаха, но не меньше пары километров.
private const val MARGIN_SHARE = 0.2
private const val MIN_MARGIN_DEG = 0.02

// Дальше этих широт проекция карты не определена.
private const val MAX_LAT = 85.0

/** Прямоугольный участок карты, в градусах. */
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
fun MapArea.withMargin(): MapArea {
    val latMargin = max((north - south) * MARGIN_SHARE, MIN_MARGIN_DEG)
    // Градус долготы короче градуса широты; чтобы поля были одинаковы на местности,
    // по долготе их берём шире.
    val middle = ((north + south) / 2).coerceIn(-MAX_LAT, MAX_LAT)
    val lonMargin = max((east - west) * MARGIN_SHARE, MIN_MARGIN_DEG / cos(middle * PI / 180))
    return MapArea(
        west = (west - lonMargin).coerceAtLeast(-180.0),
        south = (south - latMargin).coerceAtLeast(-MAX_LAT),
        east = (east + lonMargin).coerceAtMost(180.0),
        north = (north + latMargin).coerceAtMost(MAX_LAT),
    )
}

/** Сколько тайлов покрывает участок на одном масштабе. */
fun tileCount(area: MapArea, zoom: Int): Long {
    val side = 1L shl zoom
    fun column(lon: Double): Long = floor((lon + 180) / 360 * side).toLong().coerceIn(0, side - 1)
    fun row(lat: Double): Long {
        val radians = lat.coerceIn(-MAX_LAT, MAX_LAT) * PI / 180
        val y = (1 - ln(tan(radians) + 1 / cos(radians)) / PI) / 2
        return floor(y * side).toLong().coerceIn(0, side - 1)
    }
    return (column(area.east) - column(area.west) + 1) * (row(area.south) - row(area.north) + 1)
}

/** Сколько тайлов покрывает участок на всех масштабах от нулевого до [maxZoom]. */
fun pyramidTileCount(area: MapArea, maxZoom: Int): Long = (0..maxZoom).sumOf { tileCount(area, it) }

/** Самый подробный масштаб, при котором участок укладывается в [OFFLINE_TILE_BUDGET]. */
fun offlineMaxZoom(area: MapArea): Int =
    (OFFLINE_MAX_ZOOM downTo OFFLINE_MIN_DETAIL_ZOOM)
        .firstOrNull { pyramidTileCount(area, it) <= OFFLINE_TILE_BUDGET }
        ?: OFFLINE_MIN_DETAIL_ZOOM

/** Доля скачанного, от 0 до 1. */
fun downloadFraction(completed: Long, required: Long): Float =
    if (required <= 0) 0f else (completed.toFloat() / required).coerceIn(0f, 1f)

/**
 * Что известно о сохранённой карте поездки.
 *
 * @property style вид, в котором карта сохранена или сохраняется: в нём её и нужно показывать,
 *   в другом виде без сети она не нарисуется; null — сохранённой карты нет
 */
sealed interface OfflineMapState {
    val style: MapStyle? get() = null

    /** Хранилище ещё открывается либо недоступно — показывать нечего. */
    data object Unknown : OfflineMapState

    data object NotSaved : OfflineMapState

    data class Downloading(val fraction: Float, override val style: MapStyle? = null) : OfflineMapState

    /** Загрузка начата, но не идёт: приложение закрывали раньше, чем она закончилась. */
    data class Paused(val fraction: Float, override val style: MapStyle? = null) : OfflineMapState

    /** @property area сохранённый участок: по нему видно, вмещает ли он поездку после правок */
    data class Saved(val bytes: Long, val area: MapArea, override val style: MapStyle? = null) : OfflineMapState

    data object Failed : OfflineMapState
}

/**
 * Карты поездок, сохранённые для работы без сети. Слой данных знает только это
 * описание; хранит карты движок карты — см. `map/MapLibreOfflineMaps.kt`.
 */
interface OfflineMaps {
    fun observe(tripId: String): Flow<OfflineMapState>

    /** Скачивает участок для поездки в заданном виде. Если карта поездки уже была сохранена, заменяет её. */
    suspend fun download(tripId: String, area: MapArea, style: MapStyle)

    /** Продолжает загрузку, прерванную закрытием приложения или сбоем сети. */
    suspend fun resume(tripId: String)

    suspend fun remove(tripId: String)

    /** Стирает карты поездок, которых на устройстве больше нет. */
    suspend fun retainOnly(tripIds: Set<String>)
}
