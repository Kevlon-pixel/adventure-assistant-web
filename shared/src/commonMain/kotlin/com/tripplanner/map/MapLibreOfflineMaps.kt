package com.tripplanner.map

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OFFLINE_BYTE_BUDGET
import com.tripplanner.data.OFFLINE_FIRST_BYTE_BUDGET
import com.tripplanner.data.OFFLINE_FIRST_ZOOM
import com.tripplanner.data.OFFLINE_MAX_ZOOM
import com.tripplanner.data.OfflineArea
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMapTooLargeException
import com.tripplanner.data.OfflineMaps
import com.tripplanner.data.downloadFraction
import com.tripplanner.data.newId
import com.tripplanner.data.nextStep
import com.tripplanner.data.offlineMaxZoom
import com.tripplanner.model.AppJson
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.filesDir
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningReduce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import kotlinx.serialization.Serializable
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

/** Ход загрузки одного участка. */
internal data class RegionProgress(
    val status: Status,
    val completed: Long = 0,
    val required: Long = 0,
    val tileBytes: Long = 0,
    /** Шрифты и значки: они общие, но движок причисляет их к каждому участку. */
    val sharedBytes: Long = 0,
) {
    enum class Status { Unknown, Paused, Downloading, Complete, Failed }
}

/** Участок, который хранит движок карты. Равны те, за которыми стоит один и тот же участок движка. */
internal interface MapRegion {
    /** Приписка, с которой участок создан. */
    val label: String?
    val styleUrl: String

    /** null — участок не прямоугольный: приложение таких не создаёт. */
    val area: OfflineArea?
    val progress: Flow<RegionProgress>
}

/** Участки в хранилище движка. Отделены от [MapLibreOfflineMaps], чтобы проверять её без движка. */
internal interface MapRegions {
    /** Все участки в порядке создания; null — хранилище ещё открывается либо недоступно. */
    val all: Flow<List<MapRegion>?>

    /** Все участки, когда хранилище открылось; пусто, если оно недоступно. */
    suspend fun list(): List<MapRegion>

    /** Создаёт участок; сама загрузка начинается с [resume]. */
    suspend fun create(area: OfflineArea, styleUrl: String, label: String): MapRegion

    fun resume(region: MapRegion)

    fun pause(region: MapRegion)

    suspend fun delete(region: MapRegion)
}

/**
 * Приписка участка: чей он и какие участки должны быть рядом. По ней видно, что карта собрана не
 * вся, и недостающие участки можно создать, даже если приложение закрыли на полпути.
 *
 * @property map своя у каждой ступени загрузки
 * @property index номер этого участка в [areas]
 * @property download общая у всех ступеней одной загрузки
 * @property goal до каких масштабов карта должна дорасти; null — уже доросла
 * @property settled всё нужное этой ступени уже скачано предыдущими
 */
@Serializable
private data class RegionLabel(
    val trip: String,
    val map: String,
    val index: Int,
    val areas: List<OfflineArea>,
    val download: String? = null,
    val goal: List<Int>? = null,
    val settled: Boolean = false,
)

/**
 * Карта поездки целиком — одна ступень её загрузки.
 *
 * @property id отличает её от других карт той же поездки
 * @property areas какие участки в ней должны быть
 * @property regions созданные участки по номеру
 */
private data class TripMap(
    val id: Any,
    val download: Any,
    val styleUrl: String,
    val areas: List<OfflineArea>,
    val goal: List<Int>,
    val settled: Boolean,
    val regions: Map<Int, MapRegion> = emptyMap(),
) {
    /** Подробнее эта карта уже не станет: когда она скачается, загрузка окончена. */
    val isLast: Boolean get() = areas.map { it.maxZoom } == goal

    /** Участки, для которых на этой ступени уже есть что скачивать. */
    val started: List<Int> get() = areas.indices.filter { areas[it].isStarted }
}

/** Участок, который только добавляет подробность, начинается не с первой ступени либо не нужен вовсе. */
private val OfflineArea.isStarted: Boolean get() = maxZoom >= minZoom

private fun labelOf(region: MapRegion): RegionLabel? =
    region.label?.let { runCatching { AppJson.decodeFromString(RegionLabel.serializer(), it) }.getOrNull() }

/** Раньше карта состояла из одного участка, и припиской был просто id поездки. */
private fun tripOf(region: MapRegion): String? = labelOf(region)?.trip ?: region.label

/**
 * Все карты поездки, в порядке создания. Показывается последняя; остальные — её предыдущие
 * ступени и прежняя карта, которая живёт, пока новая не готова.
 */
private fun List<MapRegion>.mapsOf(tripId: String): List<TripMap> {
    val maps = LinkedHashMap<Any, TripMap>()
    for (region in this) {
        val label = labelOf(region)
        if ((label?.trip ?: region.label) != tripId) continue
        val map = if (label == null) {
            val area = region.area ?: continue
            TripMap(region, region, region.styleUrl, listOf(area), listOf(area.maxZoom), settled = false, mapOf(0 to region))
        } else {
            val known = maps.remove(label.map) ?: TripMap(
                label.map, label.download ?: label.map, region.styleUrl, label.areas,
                label.goal ?: label.areas.map { it.maxZoom }, label.settled,
            )
            known.copy(regions = known.regions + (label.index to region))
        }
        maps[map.id] = map
    }
    return maps.values.toList()
}

/**
 * Сохранённые карты на офлайн-хранилище MapLibre. Тайлы лежат в базе самого движка карты:
 * сохранённый участок он показывает без сети сам, отдельного режима для этого нет.
 * Карта поездки — один или несколько участков; чьи они, записано в приписке участка.
 *
 * Карта скачивается ступенями: сначала вся на [OFFLINE_FIRST_ZOOM], потом по масштабу подробнее.
 * Заранее вес неизвестен — центр большого города в десятки раз тяжелее пригорода, — а каждая
 * ступень показывает, хватит ли предела на следующую. Ступень — новый набор участков движка;
 * тайлы предыдущей он берёт с устройства. Предыдущая хранится до конца: если следующая перерастёт
 * предел, карта соберётся из уже скачанного, и ни одного лишнего тайла не понадобится.
 *
 * Участки качаются по очереди. Шрифты и обзорные тайлы у них общие: первый участок получает их по
 * сети, следующие берут с устройства, а вместе каждый скачал бы их сам. Заодно в пути не больше
 * двух десятков тайлов, и загрузку можно остановить быстро.
 */
class MapLibreOfflineMaps internal constructor(private val regions: MapRegions) : OfflineMaps {
    constructor() : this(MapLibreRegions())

    // Карту из нескольких участков нельзя менять с двух сторон сразу: отмена посреди создания
    // оставила бы участки, созданные после неё.
    private val lock = Mutex()

    /** Сколько загрузок карты каждой поездки сейчас ведёт приложение. */
    private val working = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val refusals = MutableStateFlow<Set<String>>(emptySet())

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(tripId: String): Flow<OfflineMapState> =
        combine(regions.all, working.map { tripId in it }.distinctUntilChanged(), ::Pair)
            .flatMapLatest { (all, isWorking) ->
                if (all == null) return@flatMapLatest flowOf(Shown(null, OfflineMapState.Unknown))
                val maps = all.mapsOf(tripId)
                val map = maps.lastOrNull() ?: return@flatMapLatest flowOf(Shown(null, OfflineMapState.NotSaved))
                val old = maps.lastOrNull { it.download != map.download && it.isLast }
                combine(maps.lastStep(), old?.progress() ?: flowOf(null)) { step, oldProgress ->
                    Shown(map.download, step.toState(isWorking, old.takeIf { oldProgress?.isComplete == true }))
                }
            }
            // После «Продолжить» движок пересчитывает скачанное с нуля: пользователю это не показываем.
            .runningReduce { before, now -> now.after(before) }
            .map { it.state }
            .distinctUntilChanged()

    override fun refused(tripId: String): Flow<Boolean> = refusals.map { tripId in it }.distinctUntilChanged()

    override fun refusalShown(tripId: String) = refusals.update { it - tripId }

    override suspend fun download(tripId: String, area: MapArea, style: MapStyle) =
        download(tripId, listOf(OfflineArea(area, offlineMaxZoom(area))), style)

    override suspend fun download(tripId: String, areas: List<OfflineArea>, style: MapStyle) = whileWorking(tripId) {
        refusalShown(tripId)
        lock.withLock {
            // Брошенные загрузки остановлены сразу: их тайлы больше не нужны.
            val unfinished = regions.list().mapsOf(tripId).filterNot { it.isSaved() }
            unfinished.forEach(::stop)
            val first = areas.map { it.copy(maxZoom = minOf(it.maxZoom, OFFLINE_FIRST_ZOOM)) }
            val id = newId()
            start(tripId, TripMap(id, id, style.url, first, areas.map { it.maxZoom }, settled = false))
            // Не стёрлось сейчас — сотрётся, когда карта будет готова.
            tryDelete(unfinished.flatMap { it.regions.values })
        }
        follow(tripId)
    }

    override suspend fun resume(tripId: String) = whileWorking(tripId) {
        lock.withLock {
            val map = regions.list().mapsOf(tripId).lastOrNull() ?: return@whileWorking
            map.started.filter { it !in map.regions }.forEach { create(tripId, map, it) }
        }
        follow(tripId)
    }

    override suspend fun cancelDownload(tripId: String) = lock.withLock {
        deleteAll(regions.list().mapsOf(tripId).filterNot { it.isSaved() }.flatMap { it.regions.values })
    }

    override suspend fun remove(tripId: String) = lock.withLock {
        deleteAll(regions.list().filter { tripOf(it) == tripId })
    }

    override suspend fun retainOnly(tripIds: Set<String>) {
        lock.withLock { deleteAll(regions.list().filter { tripOf(it) !in tripIds }) }
        // Приложение могли закрыть раньше, чем оно стёрло прежнюю карту после обновления.
        for (tripId in tripIds) {
            val maps = regions.list().mapsOf(tripId)
            if (maps.size > 1 && maps.last().isSaved()) lock.withLock { deleteOutdated(tripId, maps.last().id) }
        }
    }

    private suspend fun whileWorking(tripId: String, block: suspend () -> Unit) {
        working.update { it + (tripId to (it[tripId] ?: 0) + 1) }
        try {
            block()
        } finally {
            working.update { all ->
                val left = all.getValue(tripId) - 1
                if (left == 0) all - tripId else all + (tripId to left)
            }
        }
    }

    /**
     * Создаёт участки ступени; качать их по очереди начинает [follow], когда созданы все: сбой на
     * полпути оставляет карту приостановленной, и «Продолжить» создаст недостающие.
     */
    private suspend fun start(tripId: String, map: TripMap) = map.started.forEach { create(tripId, map, it) }

    private suspend fun create(tripId: String, map: TripMap, index: Int): MapRegion {
        val label = RegionLabel(
            tripId, map.id.toString(), index, map.areas, map.download.toString(), map.goal, map.settled,
        )
        return regions.create(map.areas[index], map.styleUrl, AppJson.encodeToString(RegionLabel.serializer(), label))
    }

    private fun stop(map: TripMap) = map.regions.values.forEach(regions::pause)

    /** Стирает все участки, даже если с каким-то не вышло; о первом сбое сообщает в конце. */
    private suspend fun deleteAll(list: List<MapRegion>) {
        tryDelete(list)?.let { throw it }
    }

    /** То же, но сбой возвращает. */
    private suspend fun tryDelete(list: List<MapRegion>): Exception? {
        val errors = list.mapNotNull { region ->
            try {
                regions.delete(region)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
        }
        return errors.firstOrNull()
    }

    /**
     * Ведёт загрузку до конца: запускает участки один за другим, переходит со ступени на ступень,
     * следит за пределом веса, а когда карта готова, стирает прежние.
     */
    private suspend fun follow(tripId: String) {
        var running: MapRegion? = null
        while (true) {
            // null — карту стёрли: следить больше не за чем.
            val step = steps(tripId).first { it == null || it.isComplete || it.isTooHeavy || it.current != running } ?: return
            val map = step.map
            val finished = lock.withLock {
                // Пока ждали очереди, карту могли удалить или заменить.
                if (regions.list().mapsOf(tripId).lastOrNull()?.id != map.id) return@withLock false
                when {
                    step.isComplete -> if (!map.isLast) advance(tripId, step)
                    step.isTooHeavy -> settle(tripId, step)
                    else -> {
                        // После сбоя движок считает загрузку идущей: чтобы он повторил запросы, её нужно начать снова.
                        if (step.isCurrentFailed) step.current?.let(regions::pause)
                        step.current?.let(regions::resume)
                        running = step.current
                    }
                }
                step.isComplete && map.isLast
            }
            if (finished) return cleanUp(tripId, map.id)
        }
    }

    /** Ход загрузки последней карты поездки; null — карт нет. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun steps(tripId: String): Flow<Step?> = regions.all.flatMapLatest { all ->
        all?.mapsOf(tripId)?.takeIf { it.isNotEmpty() }?.lastStep() ?: flowOf(null)
    }

    /** Следующая ступень. Если предела на неё не хватает, карта остаётся такой, как есть. */
    private suspend fun advance(tripId: String, step: Step) {
        val (map, progress, previous, before) = step
        val tileBytes = map.areas.mapIndexed { i, area ->
            // Обзорные масштабы намного тяжелее подробных, поэтому по возможности судим по последнему.
            val old = previous?.areas?.get(i)
                ?.takeIf { it.isStarted && it.maxZoom < area.maxZoom && it.minZoom == area.minZoom }
            val tiles = area.tiles - (old?.tiles ?: 0)
            val bytes = progress[i].tileBytes - (before?.get(i)?.tileBytes?.takeIf { old != null } ?: 0)
            if (area.isStarted) bytes / tiles else null
        }
        val next = map.areas.nextStep(map.goal, tileBytes, OFFLINE_BYTE_BUDGET - step.downloaded)
        start(tripId, if (next == map.areas) map.settledAs(next) else map.copy(id = newId(), areas = next, regions = emptyMap()))
    }

    /**
     * Ступень переросла предел: собирает карту из того, что скачано целиком. Если это первая
     * ступень, собирать не из чего — отказывается от карты.
     */
    private suspend fun settle(tripId: String, step: Step) {
        val (map, progress, previous) = step
        stop(map)
        if (previous == null) {
            refusals.update { it + tripId }
            val steps = regions.list().mapsOf(tripId).filter { it.download == map.download }
            tryDelete(steps.flatMap { it.regions.values })
            throw OfflineMapTooLargeException()
        }
        val areas = map.areas.mapIndexed { i, area ->
            if (progress[i].status == RegionProgress.Status.Complete) area else previous.areas[i]
        }
        start(tripId, map.settledAs(areas))
    }

    /** Последняя ступень из уже скачанных участков [areas]. */
    private fun TripMap.settledAs(areas: List<OfflineArea>): TripMap {
        val downloaded = areas.filter { it.isStarted }
        return copy(
            id = newId(), areas = downloaded, goal = downloaded.map { it.maxZoom }, settled = true, regions = emptyMap(),
        )
    }

    /**
     * Стирает всё, что было до готовой карты. Не вышло — пробует ещё: сама карта уже работает,
     * и сообщать пользователю не о чем. Последняя попытка — при следующем запуске приложения.
     */
    private suspend fun cleanUp(tripId: String, mapId: Any) {
        repeat(CLEANUP_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(CLEANUP_PAUSE * attempt)
            if (lock.withLock { deleteOutdated(tripId, mapId) } == null) return
        }
    }

    private suspend fun deleteOutdated(tripId: String, mapId: Any): Exception? {
        val maps = regions.list().mapsOf(tripId)
        if (maps.lastOrNull()?.id != mapId) return null
        return tryDelete(maps.dropLast(1).flatMap { it.regions.values })
    }

    private companion object {
        const val CLEANUP_ATTEMPTS = 5
        val CLEANUP_PAUSE = 2.seconds
    }
}

/**
 * Ход загрузки каждого из [TripMap.areas]; несозданный участок стоит на нуле. О сбое движок
 * сообщает без чисел, а скачанное до него никуда не делось — числа остаются прежними.
 */
private fun TripMap.progress(): Flow<List<RegionProgress>> =
    combine(
        areas.indices.map { index ->
            val missing = if (areas[index].isStarted) RegionProgress.Status.Paused else RegionProgress.Status.Complete
            regions[index]?.progress ?: flowOf(RegionProgress(missing))
        },
    ) { it.toList() }.runningReduce { before, now ->
        now.mapIndexed { i, region ->
            if (region.status == RegionProgress.Status.Failed) before[i].copy(status = region.status) else region
        }
    }

/**
 * Как идёт ступень [map].
 *
 * @property previous предыдущая ступень этой же загрузки
 */
private data class Step(
    val map: TripMap,
    val progress: List<RegionProgress>,
    val previous: TripMap?,
    val before: List<RegionProgress>?,
) {
    val isComplete: Boolean get() = progress.isComplete

    /** Участок, чья очередь качаться. */
    val current: MapRegion? get() = map.regions[currentIndex]
    val isCurrentFailed: Boolean get() = progress.getOrNull(currentIndex)?.status == RegionProgress.Status.Failed
    private val currentIndex: Int get() = progress.indexOfFirst { it.status != RegionProgress.Status.Complete }

    /** Сколько скачано за всю загрузку: участок, до которого очередь не дошла, весит как на прошлой ступени. */
    val downloaded: Long
        get() = if (before == null) progress.bytes else progress.zip(before) { now, old ->
            now.copy(tileBytes = maxOf(now.tileBytes, old.tileBytes), sharedBytes = maxOf(now.sharedBytes, old.sharedBytes))
        }.bytes

    /** Последняя ступень собрана из скачанного и ничего не добавляет. */
    val isTooHeavy: Boolean
        get() = !map.settled && downloaded > if (previous == null) OFFLINE_FIRST_BYTE_BUDGET else OFFLINE_BYTE_BUDGET

    /**
     * Готовность всей загрузки. Чем она закончится, заранее неизвестно: карта либо дорастёт до
     * желаемой подробности, либо упрётся в предел веса, — поэтому берётся то, к чему она ближе.
     */
    val fraction: Float
        get() {
            // Среднее по участкам, а не доля от суммы: полное число ресурсов участка движок узнаёт
            // не сразу, и по сумме готовность шла бы назад.
            val current = map.started.map { downloadFraction(progress[it].completed, progress[it].required) }.average().toFloat()
            val byWeight = downloadFraction(downloaded, OFFLINE_BYTE_BUDGET)
            val fraction = if (map.settled) {
                // Подробнее карта не станет: остаток пути — сборка из уже скачанного.
                byWeight + (1 - byWeight) * current
            } else {
                // Предыдущая ступень скачана целиком: ниже неё готовность не опускается.
                maxOf(current * map.share(map), previous?.let { map.share(it) } ?: 0f, byWeight)
            }
            return fraction.coerceAtMost(MAX_UNFINISHED)
        }
}

// Сто процентов — только у готовой карты.
private const val MAX_UNFINISHED = 0.99f

/** Ход последней ступени. Список не пуст. */
private fun List<TripMap>.lastStep(): Flow<Step> {
    val map = last()
    val previous = dropLast(1).lastOrNull { it.download == map.download }
    return combine(map.progress(), previous?.progress() ?: flowOf(null)) { now, before -> Step(map, now, previous, before) }
}

/** Скачана ли карта полностью. Сразу после запуска движок ещё не сказал, что с участками, — его ждём недолго. */
private suspend fun TripMap.isSaved(): Boolean = isLast && withTimeoutOrNull(STATUS_TIMEOUT) {
    progress().first { list -> list.none { it.status == RegionProgress.Status.Unknown } }
}?.isComplete == true

private val STATUS_TIMEOUT = 5.seconds

private val List<RegionProgress>.isComplete: Boolean get() = all { it.status == RegionProgress.Status.Complete }

/** Вес карты; шрифты и значки, общие для всех участков, считаются один раз. */
private val List<RegionProgress>.bytes: Long get() = sumOf { it.tileBytes } + maxOf { it.sharedBytes }

/** Какую долю этой загрузки составляет ступень [step]. */
private fun TripMap.share(step: TripMap): Float {
    val all = areas.indices.sumOf { areas[it].copy(maxZoom = goal[it]).tiles }
    return downloadFraction(step.areas.sumOf { it.tiles }, all)
}

/**
 * @param isWorking загрузку сейчас ведёт приложение: заминки между участками и ступенями — тоже загрузка
 * @param previous прежняя карта поездки, если она скачана: пока новая не готова, показывать нужно её
 */
private fun Step.toState(isWorking: Boolean, previous: TripMap?): OfflineMapState {
    val style = mapStyleOf((previous ?: map).styleUrl)
    val hasPrevious = previous != null
    val statuses = progress.map { it.status }
    return when {
        isComplete && map.isLast -> OfflineMapState.Saved(progress.bytes, map.areas.filter { it.isStarted }, mapStyleOf(map.styleUrl))
        RegionProgress.Status.Failed in statuses && RegionProgress.Status.Downloading !in statuses ->
            OfflineMapState.Failed(style, hasPrevious)
        isWorking || RegionProgress.Status.Downloading in statuses ->
            OfflineMapState.Downloading(fraction, style, hasPrevious)
        RegionProgress.Status.Unknown in statuses -> OfflineMapState.Unknown
        else -> OfflineMapState.Paused(fraction, style, hasPrevious)
    }
}

/**
 * Состояние для показа.
 *
 * @property download загрузка, к которой оно относится; null — загрузки нет
 * @property reached самая большая готовность этой загрузки
 */
private data class Shown(val download: Any?, val state: OfflineMapState, val reached: Float = state.fraction ?: 0f) {
    /** То же состояние, но с готовностью не меньше показанной раньше. */
    fun after(before: Shown): Shown {
        if (download != before.download || before.reached <= reached) return this
        val state = when (state) {
            is OfflineMapState.Downloading -> state.copy(fraction = before.reached)
            is OfflineMapState.Paused -> state.copy(fraction = before.reached)
            else -> state
        }
        return Shown(download, state, before.reached)
    }
}

private val OfflineMapState.fraction: Float?
    get() = when (this) {
        is OfflineMapState.Downloading -> fraction
        is OfflineMapState.Paused -> fraction
        else -> null
    }

/** Участки в офлайн-хранилище MapLibre. */
private class MapLibreRegions : MapRegions {
    private val storage: OfflineStorage by lazy { DefaultMapRuntime.instance.offlineStorage }

    override val all: Flow<List<MapRegion>?> get() = storage.state.map { state ->
        (state as? OfflineStorageState.Ready)?.packs?.map(::PackRegion)
    }

    override suspend fun list(): List<MapRegion> =
        (storage.state.first { it !is OfflineStorageState.Loading } as? OfflineStorageState.Ready)
            ?.packs.orEmpty().map(::PackRegion)

    override suspend fun create(area: OfflineArea, styleUrl: String, label: String): MapRegion {
        val definition = OfflinePackDefinition.TilePyramid(
            styleUrl = styleUrl,
            bounds = area.bounds.run { BoundingBox(west = west, south = south, east = east, north = north) },
            // У векторной карты тайлы от плотности экрана не зависят; значки берутся обеих плотностей.
            pixelRatio = 2f,
            minZoom = area.minZoom.toDouble(),
            maxZoom = area.maxZoom.toDouble(),
        )
        return PackRegion(storage.create(definition, label.encodeToByteArray()))
    }

    override fun resume(region: MapRegion) = storage.resume(region.pack)

    override fun pause(region: MapRegion) = storage.pause(region.pack)

    override suspend fun delete(region: MapRegion) = storage.delete(region.pack)

    private val MapRegion.pack: OfflinePack get() = (this as PackRegion).pack
}

private data class PackRegion(val pack: OfflinePack) : MapRegion {
    override val label: String? get() = pack.metadata.value?.decodeToString()
    override val styleUrl: String get() = pack.definition.styleUrl
    override val area: OfflineArea?
        get() = (pack.definition as? OfflinePackDefinition.TilePyramid)?.run {
            OfflineArea(
                MapArea(bounds.west, bounds.south, bounds.east, bounds.north),
                maxZoom?.toInt() ?: OFFLINE_MAX_ZOOM,
                minZoom.toInt(),
            )
        }
    override val progress: Flow<RegionProgress> get() = pack.downloadProgress.map { it.toRegionProgress() }
}

private fun DownloadProgress.toRegionProgress(): RegionProgress = when (this) {
    is DownloadProgress.Healthy -> RegionProgress(
        status = when (status) {
            DownloadStatus.Complete -> RegionProgress.Status.Complete
            DownloadStatus.Paused -> RegionProgress.Status.Paused
            else -> RegionProgress.Status.Downloading
        },
        completed = completedResourceCount,
        required = requiredResourceCount,
        tileBytes = completedTileBytes,
        sharedBytes = completedResourceBytes - completedTileBytes,
    )
    is DownloadProgress.Error, is DownloadProgress.TileLimitExceeded -> RegionProgress(RegionProgress.Status.Failed)
    else -> RegionProgress(RegionProgress.Status.Unknown)
}
