package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.OFFLINE_MAX_ZOOM
import com.tripplanner.data.OFFLINE_TILE_BUDGET
import com.tripplanner.data.boundsOf
import com.tripplanner.data.downloadFraction
import com.tripplanner.data.offlineMaxZoom
import com.tripplanner.data.pyramidTileCount
import com.tripplanner.data.tileCount
import com.tripplanner.data.toBbox
import com.tripplanner.data.withMargin
import com.tripplanner.map.isIdeographGlyphs
import com.tripplanner.model.GeoPoint
import com.tripplanner.ui.formatBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineMapTest {
    // Центр Калининграда и Зеленоградск: поездка по городу и поездка по области.
    private val cathedral = GeoPoint(lat = 54.7065, lon = 20.5120)
    private val amberMuseum = GeoPoint(lat = 54.7220, lon = 20.5235)
    private val zelenogradsk = GeoPoint(lat = 54.9590, lon = 20.4750)

    @Test
    fun boundsCoverEveryPoint() {
        assertNull(boundsOf(emptyList()))
        assertEquals(
            MapArea(west = 20.4750, south = 54.7065, east = 20.5235, north = 54.9590),
            boundsOf(listOf(cathedral, amberMuseum, zelenogradsk)),
        )
    }

    @Test
    fun areaIsWrittenTheWayServerReadsIt() {
        // Запад, юг, восток, север; малые и отрицательные значения — без «1.0E-5» и «-0».
        assertEquals(
            "20.400000,54.600000,20.600000,54.800000",
            MapArea(west = 20.4, south = 54.6, east = 20.6, north = 54.8).toBbox(),
        )
        assertEquals(
            "-0.000010,-33.868800,0.000000,0.000001",
            MapArea(west = -0.00001, south = -33.8688, east = -0.0000001, north = 0.000001).toBbox(),
        )
    }

    @Test
    fun singlePointGetsUsableSurroundings() {
        val area = boundsOf(listOf(cathedral))!!.withMargin()
        // Поля не меньше пары километров: одна точка без окрестностей на карте бесполезна.
        assertTrue(area.north - area.south >= 0.03)
        assertTrue(area.east - area.west >= 0.05)
        assertTrue(area.contains(boundsOf(listOf(cathedral))!!))
    }

    @Test
    fun marginGrowsWithTheArea() {
        val bounds = boundsOf(listOf(cathedral, zelenogradsk))!!
        val area = bounds.withMargin()
        assertTrue(area.contains(bounds))
        // Пятая часть размаха с каждой стороны.
        assertEquals(bounds.south - 0.2 * (bounds.north - bounds.south), area.south, 1e-9)
        assertEquals(bounds.north + 0.2 * (bounds.north - bounds.south), area.north, 1e-9)
    }

    @Test
    fun marginStaysInsideTheWorld() {
        val area = MapArea(west = -179.99, south = -84.99, east = 179.99, north = 84.99).withMargin()
        assertEquals(MapArea(west = -180.0, south = -85.0, east = 180.0, north = 85.0), area)
    }

    @Test
    fun savedAreaCoversOnlyWhatIsInside() {
        val saved = boundsOf(listOf(cathedral, amberMuseum))!!.withMargin()
        assertTrue(saved.contains(boundsOf(listOf(cathedral))!!))
        // Место добавили далеко за границей скачанного участка — карту пора обновить.
        assertFalse(saved.contains(boundsOf(listOf(cathedral, zelenogradsk))!!))
    }

    @Test
    fun tileCountFollowsTheGrid() {
        val world = MapArea(west = -180.0, south = -85.0, east = 180.0, north = 85.0)
        assertEquals(1, tileCount(world, 0))
        assertEquals(4, tileCount(world, 1))
        assertEquals(16, tileCount(world, 2))
        // Точка всегда лежит ровно в одном тайле.
        val point = boundsOf(listOf(cathedral))!!
        assertEquals(1, tileCount(point, 14))
        assertEquals(15, pyramidTileCount(point, 14))
    }

    @Test
    fun cityIsSavedInFullDetail() {
        val city = boundsOf(listOf(cathedral, amberMuseum))!!.withMargin()
        assertEquals(OFFLINE_MAX_ZOOM, offlineMaxZoom(city))
        assertTrue(pyramidTileCount(city, OFFLINE_MAX_ZOOM) < 200)
    }

    @Test
    fun largeAreaIsSavedCoarser() {
        // Вся Калининградская область: в полной детализации это тысячи тайлов.
        val region = MapArea(west = 19.6, south = 54.3, east = 22.9, north = 55.3)
        val zoom = offlineMaxZoom(region)
        assertTrue(zoom < OFFLINE_MAX_ZOOM)
        assertTrue(pyramidTileCount(region, zoom) <= OFFLINE_TILE_BUDGET)
        assertTrue(pyramidTileCount(region, zoom + 1) > OFFLINE_TILE_BUDGET)
    }

    @Test
    fun fractionIsBounded() {
        assertEquals(0f, downloadFraction(completed = 0, required = 0))
        assertEquals(0.5f, downloadFraction(completed = 50, required = 100))
        // Пока движок не пересчитал нужное число ресурсов, скачанных может оказаться больше.
        assertEquals(1f, downloadFraction(completed = 120, required = 100))
    }

    @Test
    fun onlyIdeographFontsAreSkipped() {
        val fonts = "https://tiles.openfreemap.org/fonts/Noto%20Sans%20Bold"
        // Латиница, кириллица и знаки препинания нужны подписям карты.
        assertFalse(isIdeographGlyphs("$fonts/0-255.pbf"))
        assertFalse(isIdeographGlyphs("$fonts/1024-1279.pbf"))
        assertFalse(isIdeographGlyphs("$fonts/8192-8447.pbf"))
        // Китайские иероглифы, японская азбука, корейские слоги.
        assertTrue(isIdeographGlyphs("$fonts/19968-20223.pbf"))
        assertTrue(isIdeographGlyphs("$fonts/12288-12543.pbf"))
        assertTrue(isIdeographGlyphs("$fonts/44032-44287.pbf"))
        // Адрес не шрифта — не трогаем.
        assertFalse(isIdeographGlyphs("https://tiles.openfreemap.org/styles/liberty"))
    }

    @Test
    fun bytesAreReadable() {
        assertEquals("0,5 МБ", formatBytes(512 * 1024))
        assertEquals("1 МБ", formatBytes(1024 * 1024))
        assertEquals("12,4 МБ", formatBytes((12.4 * 1024 * 1024).toLong()))
        assertEquals("120 МБ", formatBytes(120L * 1024 * 1024 + 300_000))
        // Меньше десятой доли мегабайта не показываем нулём.
        assertEquals("0,1 МБ", formatBytes(10_000))
    }
}
