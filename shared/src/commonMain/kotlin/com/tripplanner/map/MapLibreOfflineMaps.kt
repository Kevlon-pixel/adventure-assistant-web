package com.tripplanner.map

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.downloadFraction
import com.tripplanner.data.offlineMaxZoom
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.filesDir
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

// Векторная карта на данных OpenStreetMap; ключ доступа не нужен. Все виды рисуются
// из одних и тех же тайлов, значков и шрифтов — различается только описание стиля.
private const val STYLES_URL = "https://tiles.openfreemap.org/styles/"

val MapStyle.url: String get() = STYLES_URL + code

/** Вид карты по адресу стиля; null — адрес не из наших. */
fun mapStyleOf(url: String): MapStyle? = MapStyle.entries.firstOrNull { it.url == url }

/**
 * Относится ли адрес к файлу шрифта с иероглифами (китайскими, японскими, корейскими).
 * Адрес оканчивается диапазоном символов: `…/Noto Sans Bold/19968-20223.pbf`.
 */
fun isIdeographGlyphs(url: String): Boolean {
    val start = url.substringAfterLast('/').substringBefore('-').toIntOrNull() ?: return false
    return start in 0x3000..0x9FFF || start in 0xAC00..0xD7FF || start in 0xF900..0xFAFF
}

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
fun configureMapEngine() {
    val file = Path((FileKit.filesDir / "maps" / "map.db").absolutePath())
    DefaultMapRuntime.configure {
        cacheFile = file
        resourceProvider = MapResourceProvider(
            accepts = { it.kind == MapResourceKind.Glyphs && isIdeographGlyphs(it.url) },
            load = { MapResourceLoad.NoContent() },
        )
    }
}

/**
 * Сохранённые карты на офлайн-хранилище MapLibre. Тайлы лежат в базе самого движка карты:
 * сохранённый участок он показывает без сети сам, отдельного режима для этого нет.
 * К каждому участку приписан id поездки, по нему участок и находится.
 */
class MapLibreOfflineMaps : OfflineMaps {
    private val storage: OfflineStorage by lazy { DefaultMapRuntime.instance.offlineStorage }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(tripId: String): Flow<OfflineMapState> = storage.state.flatMapLatest { state ->
        if (state !is OfflineStorageState.Ready) return@flatMapLatest flowOf(OfflineMapState.Unknown)
        val pack = state.packs.lastOrNull { it.tripId == tripId }
            ?: return@flatMapLatest flowOf(OfflineMapState.NotSaved)
        pack.downloadProgress.map { it.toState(pack) }
    }

    override suspend fun download(tripId: String, area: MapArea, style: MapStyle) {
        val previous = packs().filter { it.tripId == tripId }
        val definition = OfflinePackDefinition.TilePyramid(
            styleUrl = style.url,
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

    override suspend fun resume(tripId: String) {
        packs().filter { it.tripId == tripId }.forEach(storage::resume)
    }

    override suspend fun remove(tripId: String) {
        packs().filter { it.tripId == tripId }.forEach { storage.delete(it) }
    }

    override suspend fun retainOnly(tripIds: Set<String>) {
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
        val style = mapStyleOf(pack.definition.styleUrl)
        when (status) {
            DownloadStatus.Complete if bounds != null -> OfflineMapState.Saved(
                bytes = completedResourceBytes,
                area = MapArea(bounds.west, bounds.south, bounds.east, bounds.north),
                style = style,
            )
            DownloadStatus.Paused -> OfflineMapState.Paused(fraction, style)
            else -> OfflineMapState.Downloading(fraction, style)
        }
    }
    is DownloadProgress.Error, is DownloadProgress.TileLimitExceeded -> OfflineMapState.Failed
    else -> OfflineMapState.Unknown
}
