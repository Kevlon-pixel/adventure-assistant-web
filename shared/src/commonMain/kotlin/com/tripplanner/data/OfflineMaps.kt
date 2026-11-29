package com.tripplanner.data

import com.tripplanner.model.GeoPoint
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.filesDir
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.tan
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.io.files.Path
import org.maplibre.compose.map.DefaultMapRuntime
import org.maplibre.compose.offline.DownloadProgress
import org.maplibre.compose.offline.DownloadStatus
import org.maplibre.compose.offline.OfflinePack
import org.maplibre.compose.offline.OfflinePackDefinition
import org.maplibre.compose.offline.OfflineStorage
import org.maplibre.compose.offline.OfflineStorageState
import org.maplibre.compose.offline.offlineStorage
import org.maplibre.compose.resource.MapResourceKind
import org.maplibre.compose.resource.MapResourceLoad
import org.maplibre.compose.resource.MapResourceProvider
import org.maplibre.compose.util.ExperimentalMaplibreComposeApi
import org.maplibre.spatialk.geojson.BoundingBox

// Векторная карта на данных OpenStreetMap; ключ доступа не нужен.
const val MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"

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
 * Относится ли адрес к файлу шрифта с иероглифами (китайскими, японскими, корейскими).
 * Адрес оканчивается диапазоном символов: `…/Noto Sans Bold/19968-20223.pbf`.
 */
fun isIdeographGlyphs(url: String): Boolean {
    val start = url.substringAfterLast('/').substringBefore('-').toIntOrNull() ?: return false
    return start in 0x3000..0x9FFF || start in 0xAC00..0xD7FF || start in 0xF900..0xFAFF
}

/** Что известно о сохранённой карте поездки. */
sealed interface OfflineMapState {
    /** Хранилище ещё открывается либо недоступно — показывать нечего. */
    data object Unknown : OfflineMapState

    data object NotSaved : OfflineMapState

    data class Downloading(val fraction: Float) : OfflineMapState

    /** Загрузка начата, но не идёт: приложение закрывали раньше, чем она закончилась. */
    data class Paused(val fraction: Float) : OfflineMapState

    /** @property area сохранённый участок: по нему видно, вмещает ли он поездку после правок */
    data class Saved(val bytes: Long, val area: MapArea) : OfflineMapState

    data object Failed : OfflineMapState
}

/**
 * Карты поездок, сохранённые для работы без сети. Тайлы лежат в базе самого движка карты:
 * сохранённый участок он показывает без сети сам, отдельного режима для этого нет.
 * К каждому участку приписан id поездки, по нему участок и находится.
 */
class OfflineMaps {
    private val storage: OfflineStorage by lazy { DefaultMapRuntime.instance.offlineStorage }

    /**
     * Настраивает движок карты; вызывается до первого показа карты.
     *
     * База карты переносится из каталога кэша в каталог данных приложения: кэш система
     * вправе стереть, когда на устройстве мало места.
     *
     * Шрифты иероглифов движок не получает: вместо запроса в сеть ему сразу отдаётся пустой
     * ответ. Иначе в каждый сохраняемый участок попадают все иероглифы всех шрифтов карты —
     * около 55 МБ против 10 МБ на всё остальное. Цена — иероглифы на карте не рисуются.
     */
    @OptIn(ExperimentalMaplibreComposeApi::class)
    fun configure() {
        val file = Path((FileKit.filesDir / "maps" / "map.db").absolutePath())
        DefaultMapRuntime.configure {
            cacheFile = file
            resourceProvider = MapResourceProvider(
                accepts = { it.kind == MapResourceKind.Glyphs && isIdeographGlyphs(it.url) },
                load = { MapResourceLoad.NoContent() },
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(tripId: String): Flow<OfflineMapState> = storage.state.flatMapLatest { state ->
        if (state !is OfflineStorageState.Ready) return@flatMapLatest flowOf(OfflineMapState.Unknown)
        val pack = state.packs.lastOrNull { it.tripId == tripId }
            ?: return@flatMapLatest flowOf(OfflineMapState.NotSaved)
        pack.downloadProgress.map { it.toState(pack) }
    }

    /** Скачивает участок для поездки. Если карта поездки уже была сохранена, заменяет её. */
    suspend fun download(tripId: String, area: MapArea) {
        val previous = packs().filter { it.tripId == tripId }
        val definition = OfflinePackDefinition.TilePyramid(
            styleUrl = MAP_STYLE,
            bounds = BoundingBox(west = area.west, south = area.south, east = area.east, north = area.north),
            // У векторной карты тайлы от плотности экрана не зависят; значки берутся обеих плотностей.
            pixelRatio = 2f,
            maxZoom = offlineMaxZoom(area).toDouble(),
        )
        val pack = storage.create(definition, tripId.encodeToByteArray())
        storage.resume(pack)
        // Прежний участок стираем после создания нового: общие тайлы остаются и повторно не качаются.
        previous.forEach { storage.delete(it) }
    }

    /** Продолжает загрузку, прерванную закрытием приложения или сбоем сети. */
    suspend fun resume(tripId: String) {
        packs().filter { it.tripId == tripId }.forEach(storage::resume)
    }

    suspend fun remove(tripId: String) {
        packs().filter { it.tripId == tripId }.forEach { storage.delete(it) }
    }

    /** Стирает карты поездок, которых на устройстве больше нет. */
    suspend fun retainOnly(tripIds: Set<String>) {
        packs().filter { it.tripId !in tripIds }.forEach { storage.delete(it) }
    }

    private suspend fun packs(): Set<OfflinePack> =
        (storage.state.first { it !is OfflineStorageState.Loading } as? OfflineStorageState.Ready)?.packs.orEmpty()
}

private val OfflinePack.tripId: String? get() = metadata.value?.decodeToString()

private fun DownloadProgress.toState(pack: OfflinePack): OfflineMapState = when (this) {
    is DownloadProgress.Healthy -> {
        val fraction = downloadFraction(completedResourceCount, requiredResourceCount)
        val bounds = (pack.definition as? OfflinePackDefinition.TilePyramid)?.bounds
        when (status) {
            DownloadStatus.Complete if bounds != null -> OfflineMapState.Saved(
                bytes = completedResourceBytes,
                area = MapArea(bounds.west, bounds.south, bounds.east, bounds.north),
            )
            DownloadStatus.Paused -> OfflineMapState.Paused(fraction)
            else -> OfflineMapState.Downloading(fraction)
        }
    }
    is DownloadProgress.Error, is DownloadProgress.TileLimitExceeded -> OfflineMapState.Failed
    else -> OfflineMapState.Unknown
}
