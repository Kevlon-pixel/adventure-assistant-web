package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.MapStyle
import com.tripplanner.data.OfflineArea
import com.tripplanner.data.OfflineMapState
import com.tripplanner.data.OfflineMapTooLargeException
import com.tripplanner.data.tileCount
import com.tripplanner.map.MapLibreOfflineMaps
import com.tripplanner.map.MapRegion
import com.tripplanner.map.MapRegions
import com.tripplanner.map.RegionProgress
import com.tripplanner.map.RegionProgress.Status
import com.tripplanner.map.url
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Карта поездки из нескольких участков: снаружи она одна. */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineRegionsTest {
    private class FakeRegion(override val area: OfflineArea, override val styleUrl: String, override val label: String) :
        MapRegion {
        override val progress = MutableStateFlow(RegionProgress(Status.Paused))
        var resumes = 0
        var pauses = 0

        fun report(status: Status, completed: Long = 0, tileBytes: Long = 0, sharedBytes: Long = 0) {
            progress.value = RegionProgress(status, completed, required = 100, tileBytes, sharedBytes)
        }

        fun finish(tileBytes: Long = 1000) = report(Status.Complete, 100, tileBytes, sharedBytes = 500)
    }

    private class FakeRegions : MapRegions {
        override val all = MutableStateFlow<List<FakeRegion>?>(emptyList())
        val now: List<FakeRegion> get() = all.value.orEmpty()

        /** Сколько участков ещё удастся создать. */
        var room = Int.MAX_VALUE
        var undeletable: FakeRegion? = null

        /** Создание участков ждёт, пока его не отпустят. */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun list(): List<MapRegion> = now

        override suspend fun create(area: OfflineArea, styleUrl: String, label: String): MapRegion {
            gate?.await()
            check(room-- > 0) { "storage is full" }
            return FakeRegion(area, styleUrl, label).also { all.value = now + it }
        }

        override fun resume(region: MapRegion) {
            (region as FakeRegion).resumes++
            region.report(Status.Downloading, region.progress.value.completed)
        }

        override fun pause(region: MapRegion) {
            (region as FakeRegion).pauses++
            region.report(Status.Paused, region.progress.value.completed)
        }

        override suspend fun delete(region: MapRegion) {
            check(region != undeletable) { "disk error" }
            all.value = now - region as FakeRegion
        }
    }

    private val storage = FakeRegions()
    private val maps = MapLibreOfflineMaps(storage)
    private val newYork = OfflineArea(MapArea(-74.1, 40.64, -73.9, 40.78), maxZoom = 14)
    private val tbilisi = OfflineArea(MapArea(44.7, 41.62, 44.93, 41.76), maxZoom = 14)
    private val areas = listOf(newYork, tbilisi)

    private suspend fun state(trip: String = "trip") = maps.observe(trip).first()

    private fun TestScope.download(trip: String = "trip", areas: List<OfflineArea> = this@OfflineRegionsTest.areas) {
        backgroundScope.launch { maps.download(trip, areas, MapStyle.Dark) }
        runCurrent()
    }

    /** Участки последней ступени. */
    private fun step(size: Int = areas.size) = storage.now.takeLast(size)

    private fun zooms() = storage.now.map { it.area.maxZoom }

    /** Докачивает ступени одну за другой, пока карта не готова. */
    private fun TestScope.finishAll(size: Int = areas.size) = repeat(4) { finishStep(size) }

    private fun TestScope.finishStep(size: Int = areas.size) {
        step(size).forEach { it.finish() }
        runCurrent()
    }

    @Test
    fun mapGrowsStepByStepAndIsSavedOnlyAtTheEnd() = runTest {
        download()
        assertEquals(listOf(11, 11), zooms())
        assertEquals(areas.map { it.bounds }, step().map { it.area.bounds })
        assertEquals(OfflineMapState.Downloading(0f, MapStyle.Dark), state())

        var last = 0f
        for (zoom in 11..13) {
            step().forEach { it.finish() }
            runCurrent()
            assertEquals(listOf(zoom + 1, zoom + 1), step().map { it.area.maxZoom })
            // Готовность не идёт назад, хотя у новой ступени пока ничего не скачано.
            val fraction = assertIs<OfflineMapState.Downloading>(state()).fraction
            assertTrue(fraction > last)
            last = fraction
        }
        step()[0].finish()
        runCurrent()
        assertIs<OfflineMapState.Downloading>(state())
        step()[1].finish(tileBytes = 2000)
        runCurrent()

        // Шрифты у участков общие и в размере учтены один раз; прошлые ступени стёрты.
        assertEquals(OfflineMapState.Saved(3500, areas, MapStyle.Dark), state())
        assertEquals(areas, storage.now.map { it.area })
        assertEquals(OfflineMapState.NotSaved, state("other"))
    }

    @Test
    fun detailInsideCoarseAreaStartsWhenItHasSomethingToAdd() = runTest {
        val region = OfflineArea(MapArea(20.0, 54.0, 21.0, 55.0), maxZoom = 13)
        val detail = OfflineArea(MapArea(20.4, 54.6, 20.6, 54.8), maxZoom = 14, minZoom = 14, isDetail = true)
        download(areas = listOf(region, detail))
        assertEquals(listOf(region.copy(maxZoom = 11)), storage.now.map { it.area })
        repeat(3) { finishStep(size = 1) }

        assertEquals(listOf(region, detail), step().map { it.area })
        step().forEach { it.finish() }
        runCurrent()
        assertEquals(listOf(region, detail), assertIs<OfflineMapState.Saved>(state()).areas)
    }

    /** Область целиком подробной не вышла: подробность достаётся городам внутри неё. */
    @Test
    fun townsGetDetailWhenTheRegionIsTooHeavy() = runTest {
        val region = OfflineArea(MapArea(20.0, 54.0, 21.0, 55.0), maxZoom = 14)
        val town = OfflineArea(MapArea(20.4, 54.6, 20.45, 54.63), maxZoom = 14, minZoom = 15, isDetail = true)
        download(areas = listOf(region, town))
        finishStep(size = 1)
        val weight = 100L * 1024 * tileCount(region.bounds, 12)
        step(1).single().finish(weight)
        runCurrent()
        repeat(3) {
            step()[0].finish(weight)
            step()[1].finish()
            runCurrent()
        }

        val areas = assertIs<OfflineMapState.Saved>(state()).areas
        assertEquals(listOf(region.copy(maxZoom = 12), town.copy(minZoom = 13)), areas)
    }

    @Test
    fun failedAreaKeepsMapUnfinishedAndRetryDownloadsOnlyIt() = runTest {
        download()
        val (first, second) = storage.now
        first.finish()
        runCurrent()
        second.report(Status.Failed)
        runCurrent()
        assertEquals(OfflineMapState.Failed(MapStyle.Dark), state())

        backgroundScope.launch { maps.resume("trip") }
        runCurrent()
        assertEquals(listOf(1, 2), listOf(first.resumes, second.resumes))
        // Без остановки движок не повторил бы запросы: для него загрузка ещё идёт.
        assertEquals(1, second.pauses)

        finishAll()
        assertIs<OfflineMapState.Saved>(state())
    }

    /** Вместе участки скачали бы общие шрифты и обзорные тайлы каждый для себя. */
    @Test
    fun areasAreDownloadedOneAtATime() = runTest {
        val closed = backgroundScope.launch { maps.download("trip", areas, MapStyle.Dark) }
        runCurrent()
        repeat(4) {
            val (first, second) = step()
            assertEquals(listOf(Status.Downloading, Status.Paused), step().map { it.progress.value.status })
            first.finish()
            runCurrent()
            assertEquals(listOf(1, 1), listOf(first.resumes, second.resumes))
            if (it < 3) finishStep()
        }
        // После «Продолжить» — тоже по одному, с того, на котором остановились.
        closed.cancel()
        step()[1].report(Status.Paused)
        backgroundScope.launch { maps.resume("trip") }
        runCurrent()
        assertEquals(listOf(1, 2), step().map { it.resumes })
    }

    @Test
    fun areaThatWasNotCreatedIsCreatedOnRetry() = runTest {
        storage.room = 1
        assertFailsWith<IllegalStateException> { maps.download("trip", areas, MapStyle.Dark) }
        // Созданный участок мог бы скачаться и сам, но карта от этого не готова.
        storage.now.single().finish()
        assertIs<OfflineMapState.Paused>(state())

        storage.room = Int.MAX_VALUE
        backgroundScope.launch { maps.resume("trip") }
        runCurrent()
        assertEquals(areas.map { it.bounds }, storage.now.map { it.area.bounds })
        assertEquals(MapStyle.Dark.url, storage.now[1].styleUrl)

        finishAll()
        assertEquals(areas, assertIs<OfflineMapState.Saved>(state()).areas)
    }

    @Test
    fun appClosedBetweenStepsContinuesFromTheSamePlace() = runTest {
        val closed = backgroundScope.launch { maps.download("trip", areas, MapStyle.Dark) }
        runCurrent()
        closed.cancel()
        step().forEach { it.finish() }
        // Всё, что есть, скачано, но подробность ещё не та: карта не готова.
        val reopened = MapLibreOfflineMaps(storage)
        assertIs<OfflineMapState.Paused>(reopened.observe("trip").first())

        backgroundScope.launch { reopened.resume("trip") }
        runCurrent()
        assertEquals(listOf(12, 12), step().map { it.area.maxZoom })
    }

    @Test
    fun previousMapLivesUntilTheNewOneIsReady() = runTest {
        download()
        finishAll()
        val old = storage.now

        download(areas = listOf(tbilisi))
        assertTrue(storage.now.containsAll(old))

        finishAll(size = 1)
        assertEquals(listOf(tbilisi), storage.now.map { it.area })
        assertTrue(storage.now.none { it in old })
    }

    @Test
    fun abandonedDownloadIsReplaced() = runTest {
        download()
        val abandoned = storage.now
        download(areas = listOf(tbilisi))
        assertTrue(storage.now.none { it in abandoned })
        finishAll(size = 1)
        assertEquals(listOf(tbilisi), assertIs<OfflineMapState.Saved>(state()).areas)
    }

    /** Пока участок не удалось стереть, качать его дальше всё равно незачем. */
    @Test
    fun abandonedDownloadIsStoppedEvenIfNotErased() = runTest {
        download()
        val abandoned = storage.now.first()
        storage.undeletable = abandoned
        download(areas = listOf(tbilisi))
        assertEquals(Status.Paused, abandoned.progress.value.status)
        assertEquals(1, abandoned.pauses)
    }

    private fun TestScope.downloadLight() {
        backgroundScope.launch { runCatching { maps.download("trip", listOf(tbilisi), MapStyle.Light) } }
        runCurrent()
    }

    /** Без сети рисуется только скачанный вид, поэтому до конца загрузки карту показываем в прежнем. */
    @Test
    fun previousMapIsShownUntilTheNewOneIsReady() = runTest {
        assertEquals(false, state().hasPrevious)
        download()
        assertEquals(false, state().hasPrevious)
        finishAll()

        downloadLight()
        assertEquals(OfflineMapState.Downloading(0f, MapStyle.Dark, hasPrevious = true), state())
        assertEquals(
            OfflineMapState.Paused(0f, MapStyle.Dark, hasPrevious = true),
            MapLibreOfflineMaps(storage).run { step(1).single().report(Status.Paused); observe("trip").first() },
        )
        step(1).single().report(Status.Failed)
        runCurrent()
        assertEquals(OfflineMapState.Failed(MapStyle.Dark, hasPrevious = true), state())

        finishAll(size = 1)
        assertEquals(MapStyle.Light, assertIs<OfflineMapState.Saved>(state()).style)
    }

    @Test
    fun cancelKeepsThePreviousMap() = runTest {
        download()
        finishAll()
        val old = storage.now
        downloadLight()
        finishStep(size = 1)

        maps.cancelDownload("trip")
        runCurrent()
        assertEquals(old, storage.now)
        assertEquals(MapStyle.Dark, assertIs<OfflineMapState.Saved>(state()).style)
        // Карта успела скачаться раньше отмены.
        maps.cancelDownload("trip")
        assertEquals(old, storage.now)
    }

    @Test
    fun cancelOfTheFirstDownloadLeavesNothing() = runTest {
        download()
        finishStep()
        maps.cancelDownload("trip")
        assertTrue(storage.now.isEmpty())
    }

    /** После «Продолжить» движок считает скачанное заново. */
    @Test
    fun progressDoesNotGoBack() = runTest {
        download()
        finishStep()
        val shown = mutableListOf<OfflineMapState>()
        backgroundScope.launch { maps.observe("trip").collect { shown += it } }
        step()[0].finish()
        runCurrent()
        val before = assertIs<OfflineMapState.Downloading>(shown.last()).fraction
        val region = step()[1]
        region.report(Status.Downloading, completed = 90)
        runCurrent()
        val reached = assertIs<OfflineMapState.Downloading>(shown.last()).fraction
        assertTrue(reached > before)
        region.report(Status.Failed)
        runCurrent()
        assertIs<OfflineMapState.Failed>(shown.last())
        region.report(Status.Downloading, completed = 1)
        runCurrent()
        assertEquals(reached, assertIs<OfflineMapState.Downloading>(shown.last()).fraction)

        // Новая загрузка начинается с нуля.
        downloadLight()
        assertEquals(0f, assertIs<OfflineMapState.Downloading>(shown.last()).fraction)
    }

    @Test
    fun outdatedMapIsErasedEvenAfterFailedAttempts() = runTest {
        download()
        finishAll()
        val stuck = storage.now.first()
        storage.undeletable = stuck
        download(areas = listOf(tbilisi))
        finishAll(size = 1)
        // Новая карта готова, хотя прежняя не стёрлась.
        assertIs<OfflineMapState.Saved>(state())
        assertTrue(stuck in storage.now)

        storage.undeletable = null
        advanceTimeBy(1.minutes)
        assertEquals(listOf(tbilisi), storage.now.map { it.area })
    }

    @Test
    fun outdatedMapLeftByClosedAppIsErasedOnStart() = runTest {
        download()
        finishAll()
        val stuck = storage.now.first()
        storage.undeletable = stuck
        download(areas = listOf(tbilisi))
        finishAll(size = 1)
        storage.undeletable = null

        MapLibreOfflineMaps(storage).retainOnly(setOf("trip"))
        assertEquals(listOf(tbilisi), storage.now.map { it.area })
    }

    @Test
    fun cancelAndCleanupRemoveEveryArea() = runTest {
        download()
        finishAll()
        download()
        download("other")
        maps.remove("trip")
        assertEquals(OfflineMapState.NotSaved, state())
        assertEquals(2, storage.now.size)

        // Выход из аккаунта: поездок на устройстве не осталось.
        maps.retainOnly(emptySet())
        assertTrue(storage.now.isEmpty())
    }

    @Test
    fun cancelWaitsForAreasBeingCreated() = runTest {
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        download()
        backgroundScope.launch { maps.remove("trip") }
        runCurrent()

        gate.complete(Unit)
        runCurrent()
        // Участки, созданные после отмены, остались бы на устройстве навсегда.
        assertTrue(storage.now.isEmpty())
    }

    @Test
    fun undeletableAreaDoesNotKeepTheOthers() = runTest {
        download()
        storage.undeletable = storage.now.first()

        assertFailsWith<IllegalStateException> { maps.remove("trip") }
        assertEquals(1, storage.now.size)

        storage.undeletable = null
        maps.remove("trip")
        assertTrue(storage.now.isEmpty())
    }

    private suspend fun savedBefore(trip: String, zoom: Int = 13) =
        storage.create(newYork.copy(maxZoom = zoom), MapStyle.Standard.url, label = trip) as FakeRegion

    @Test
    fun mapSavedByThePreviousVersionStillWorks() = runTest {
        savedBefore("trip").finish()
        savedBefore("other").finish()

        assertEquals(OfflineMapState.Saved(1500, listOf(newYork.copy(maxZoom = 13)), MapStyle.Standard), state())

        maps.retainOnly(setOf("trip"))
        assertEquals("trip", storage.now.single().label)
        // Обновление заменяет её картой из участков.
        download()
        finishAll()
        assertEquals(areas, storage.now.map { it.area })
        savedBefore("other").finish()
        maps.remove("other")
        assertEquals(2, storage.now.size)
    }

    /** Приписки, с которыми карты сохраняла первая сборка с участками: признака подробности в них нет. */
    private suspend fun savedInStages(goal: String, settled: Boolean): List<FakeRegion> {
        val region = """{"bounds":{"west":20.0,"south":54.0,"east":21.0,"north":55.0},"max_zoom":13}"""
        val town = """{"bounds":{"west":20.4,"south":54.6,"east":20.6,"north":54.8},"max_zoom":14,"min_zoom":14}"""
        val areas = listOf(
            OfflineArea(MapArea(20.0, 54.0, 21.0, 55.0), 13),
            OfflineArea(MapArea(20.4, 54.6, 20.6, 54.8), 14, 14),
        )
        return areas.mapIndexed { i, area ->
            val label = """{"trip":"trip","map":"m","index":$i,"areas":[$region,$town],"download":"d","goal":$goal,"settled":$settled}"""
            storage.create(area, MapStyle.Dark.url, label) as FakeRegion
        }
    }

    @Test
    fun mapSavedInStagesByThePreviousVersionIsRecognizedAndErased() = runTest {
        for (settled in listOf(false, true)) {
            savedInStages(goal = "[13,14]", settled).forEach { it.finish() }
            val saved = assertIs<OfflineMapState.Saved>(state())
            assertEquals(listOf(13, 14), saved.areas.map { it.maxZoom })
            assertEquals(MapStyle.Dark, saved.style)
            maps.remove("trip")
            assertTrue(storage.now.isEmpty())
        }
    }

    @Test
    fun downloadInterruptedInThePreviousVersionIsFinishedOrCancelled() = runTest {
        savedInStages(goal = "[14,14]", settled = false).forEach { it.finish() }
        assertIs<OfflineMapState.Paused>(state())
        backgroundScope.launch { maps.resume("trip") }
        runCurrent()
        finishAll()
        assertIs<OfflineMapState.Saved>(state())
        maps.remove("trip")

        savedInStages(goal = "[14,14]", settled = false)
        maps.cancelDownload("trip")
        assertTrue(storage.now.isEmpty())
    }

    @Test
    fun interruptedMapOfThePreviousVersionIsResumed() = runTest {
        val region = savedBefore("trip")
        assertIs<OfflineMapState.Paused>(state())
        backgroundScope.launch { maps.resume("trip") }
        runCurrent()
        assertEquals(1, region.resumes)
        region.finish()
        runCurrent()
        assertIs<OfflineMapState.Saved>(state())
        assertEquals(listOf(region), storage.now)
    }

    // --- Предел веса. Числа, а не константа приложения: условия сервера — 50 МБ. ---

    private fun megabytes(count: Int) = count * 1024L * 1024

    @Test
    fun stepThatDoesNotFitIsNotStarted() = runTest {
        download()
        finishStep()
        step()[0].finish(tileBytes = megabytes(3))
        step()[1].finish(tileBytes = megabytes(28))
        runCurrent()

        // Скачан 31 МБ: подробность не растёт, карта готова из того, что есть.
        assertEquals(listOf(12, 12), step().map { it.area.maxZoom })
        step().forEach { it.finish(tileBytes = megabytes(18)) }
        runCurrent()
        assertEquals(listOf(12, 12), assertIs<OfflineMapState.Saved>(state()).areas.map { it.maxZoom })
        assertEquals(2, storage.now.size)
        assertFalse(maps.refused("trip").first())
    }

    @Test
    fun stepThatOutgrewTheLimitFallsBackToWhatIsDownloaded() = runTest {
        download()
        repeat(2) { finishStep() }
        val heavy = step()
        heavy[0].finish(tileBytes = megabytes(20))
        heavy[1].report(Status.Downloading, completed = 60, tileBytes = megabytes(25))
        runCurrent()

        // Готовый город остаётся подробным, недокачанный берётся с прошлой ступени.
        assertEquals(1, heavy[1].pauses)
        assertEquals(listOf(13, 12), step().map { it.area.maxZoom })
        assertEquals(MapStyle.Dark, state().style)
        // Тайлы держат прежние участки: пока карта не собрана, стирать их нельзя.
        assertTrue(storage.now.containsAll(heavy))
        // Скачивать ей нечего, поэтому вес самой карты загрузку уже не прерывает.
        step()[0].finish(tileBytes = megabytes(20))
        step()[1].report(Status.Downloading, 90, tileBytes = megabytes(22))
        runCurrent()
        step()[1].finish(tileBytes = megabytes(22))
        runCurrent()
        assertEquals(listOf(13, 12), assertIs<OfflineMapState.Saved>(state()).areas.map { it.maxZoom })
        assertEquals(2, storage.now.size)
    }

    /** Одни обзорные тайлы заняли почти весь предел: карта сохраняется, но подробнее не становится. */
    @Test
    fun heavyFirstStepIsKeptButDoesNotGrow() = runTest {
        download()
        step().forEach { it.finish(tileBytes = megabytes(19)) }
        runCurrent()
        assertEquals(listOf(11, 11), step().map { it.area.maxZoom })
        step().forEach { it.finish(tileBytes = megabytes(19)) }
        runCurrent()

        assertEquals(listOf(11, 11), assertIs<OfflineMapState.Saved>(state()).areas.map { it.maxZoom })
        assertFalse(maps.refused("trip").first())
    }

    /** Первой ступени отдана часть запаса: перебор обычного предела посреди неё — ещё не отказ. */
    @Test
    fun firstStepMayExceedTheUsualLimitWhileDownloading() = runTest {
        download()
        step()[0].finish(tileBytes = megabytes(19))
        runCurrent()
        step()[1].report(Status.Downloading, completed = 90, tileBytes = megabytes(19))
        runCurrent()

        assertFalse(maps.refused("trip").first())
        assertIs<OfflineMapState.Downloading>(state())
        assertEquals(listOf(11, 11), zooms())
    }

    /** Второй участок ещё не начат, но его тайлы с прошлых ступеней уже скачаны. */
    @Test
    fun areasWaitingForTheirTurnKeepTheirWeight() = runTest {
        download()
        finishStep()
        step()[0].finish(tileBytes = 1000)
        step()[1].finish(tileBytes = megabytes(20))
        runCurrent()
        assertEquals(13, step()[0].area.maxZoom)

        step()[0].report(Status.Downloading, 60, tileBytes = megabytes(22))
        runCurrent()
        assertEquals(listOf(12, 12), step().map { it.area.maxZoom })
    }

    /** Карта, которую остановил вес, до желаемой подробности не дорастает, но ход доходит почти до конца. */
    @Test
    fun progressReachesTheEndWhenWeightStopsTheMap() = runTest {
        download()
        val shown = mutableListOf<OfflineMapState>()
        backgroundScope.launch { maps.observe("trip").collect { shown += it } }
        runCurrent()
        // Последняя ступень — сборка из скачанного: весит она столько же.
        for (weight in listOf(6, 11, 11)) {
            for (region in step()) {
                for (part in 1..4) {
                    region.report(Status.Downloading, completed = part * 24L, tileBytes = megabytes(weight) * part / 4)
                    runCurrent()
                }
                region.finish(tileBytes = megabytes(weight))
                runCurrent()
            }
        }
        val fractions = shown.filterIsInstance<OfflineMapState.Downloading>().map { it.fraction }

        assertEquals(listOf(12, 12), assertIs<OfflineMapState.Saved>(shown.last()).areas.map { it.maxZoom })
        assertEquals(fractions.sorted(), fractions)
        assertTrue(fractions.last() > 0.9f && fractions.last() < 1f)
        // Скачки — не больше одной порции тайлов.
        assertTrue(fractions.zipWithNext { a, b -> b - a }.max() < 0.2f, "$fractions")
    }

    @Test
    fun unfinishedMapNeverShowsHundredPercent() = runTest {
        download()
        repeat(3) { finishStep() }
        step().forEach { it.report(Status.Downloading, completed = 100, tileBytes = megabytes(1)) }
        runCurrent()
        assertTrue(assertIs<OfflineMapState.Downloading>(state()).fraction < 1f)
    }

    /** Следующая ступень оценивается по последнему масштабу: обзорные тайлы намного тяжелее. */
    @Test
    fun overviewTilesDoNotDistortThePrice() = runTest {
        suspend fun zoomAfter(overview: Long, tile: Long): Int {
            storage.all.value = emptyList()
            download(areas = listOf(newYork))
            step(1).single().finish(tileBytes = overview)
            runCurrent()
            step(1).single().finish(tileBytes = overview + tile * tileCount(newYork.bounds, 12))
            runCurrent()
            return step(1).single().area.maxZoom
        }
        assertEquals(13, zoomAfter(overview = megabytes(25), tile = 50 * 1024))
        assertEquals(12, zoomAfter(overview = 1000, tile = 1300 * 1024))
    }

    /** Одиннадцатый масштаб скачан, на двенадцатый предела не хватило: грубая карта лучше отказа. */
    @Test
    fun mapStaysCoarseInsteadOfBeingRefused() = runTest {
        download()
        step().forEach { it.finish(tileBytes = megabytes(16)) }
        runCurrent()
        step()[0].finish(tileBytes = megabytes(20))
        runCurrent()
        step()[1].report(Status.Downloading, 90, tileBytes = megabytes(21))
        runCurrent()
        finishStep()

        assertEquals(listOf(12, 11), assertIs<OfflineMapState.Saved>(state()).areas.map { it.maxZoom })
        assertFalse(maps.refused("trip").first())
    }

    @Test
    fun failedAreaKeepsItsWeight() = runTest {
        download()
        repeat(2) { finishStep() }
        val heavy = step()
        heavy[0].report(Status.Downloading, 50, tileBytes = megabytes(25))
        runCurrent()
        heavy[0].report(Status.Failed)
        runCurrent()
        heavy[1].report(Status.Downloading, 50, tileBytes = megabytes(20))
        runCurrent()

        assertEquals(listOf(12, 12), step().map { it.area.maxZoom })
        assertTrue(heavy.all { it.pauses == 1 })
    }

    @Test
    fun weightIsWatchedAfterResumeToo() = runTest {
        val closed = backgroundScope.launch { maps.download("trip", areas, MapStyle.Dark) }
        runCurrent()
        repeat(2) { finishStep() }
        closed.cancel()
        backgroundScope.launch { maps.resume("trip") }
        runCurrent()

        step()[0].report(Status.Downloading, 60, tileBytes = megabytes(45))
        runCurrent()
        assertEquals(listOf(12, 12), step().map { it.area.maxZoom })
    }

    @Test
    fun mapTooHeavyEvenWhenCoarseIsRefusedAndPreviousOneStays() = runTest {
        download()
        finishAll()
        val old = storage.now

        val download = backgroundScope.async { runCatching { maps.download("trip", listOf(newYork), MapStyle.Light) } }
        runCurrent()
        step(1).single().report(Status.Downloading, 60, tileBytes = megabytes(45))
        runCurrent()

        assertIs<OfflineMapTooLargeException>(download.await().exceptionOrNull())
        assertEquals(old, storage.now)
        assertEquals(MapStyle.Dark, assertIs<OfflineMapState.Saved>(state()).style)
        // Причина ждёт, пока её покажут, даже если экран был закрыт.
        assertTrue(maps.refused("trip").first())
        maps.refusalShown("trip")
        assertFalse(maps.refused("trip").first())
    }

    @Test
    fun weightOfReplacedMapDoesNotAffectTheNewOne() = runTest {
        download()
        val old = storage.now
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        download(areas = listOf(tbilisi))
        // Новая карта ещё создаётся, а в прежнюю пришли последние тяжёлые тайлы.
        old[0].report(Status.Downloading, 60, tileBytes = megabytes(45))
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertFalse(maps.refused("trip").first())
        assertEquals(listOf(tbilisi.copy(maxZoom = 11)), storage.now.map { it.area })
    }

    @Test
    fun unavailableStorageShowsNothing() = runTest {
        storage.all.value = null
        assertEquals(OfflineMapState.Unknown, state())
    }
}
