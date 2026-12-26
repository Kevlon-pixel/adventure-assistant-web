package com.tripplanner

import com.tripplanner.data.MapArea
import com.tripplanner.data.OFFLINE_MAX_ZOOM
import com.tripplanner.data.OFFLINE_TILE_BUDGET
import com.tripplanner.data.OFFLINE_USEFUL_ZOOM
import com.tripplanner.data.OfflineArea
import com.tripplanner.data.boundsOf
import com.tripplanner.data.cover
import com.tripplanner.data.nextStep
import com.tripplanner.data.offlineMaxZoom
import com.tripplanner.data.offlineNeeds
import com.tripplanner.data.planOfflineAreas
import com.tripplanner.data.tileCount
import com.tripplanner.data.withMargin
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.TripDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Деление карты поездки на участки и бюджет тайлов. */
class OfflineAreasTest {
    private val cathedral = GeoPoint(lat = 54.7065, lon = 20.5120)
    private val amberMuseum = GeoPoint(lat = 54.7220, lon = 20.5235)
    private val zelenogradsk = GeoPoint(lat = 54.9590, lon = 20.4750)

    private val newYork = city("Нью-Йорк", 40.7128, -74.0060, radiusKm = 15.0)
    private val tbilisi = city("Тбилиси", 41.6941, 44.8337, radiusKm = 15.0)

    private fun city(name: String, lat: Double, lon: Double, radiusKm: Double) =
        TripDestination(name = name, lat = lat, lon = lon, radiusKm = radiusKm, days = 1)

    private fun needs(places: List<GeoPoint> = emptyList(), cities: List<TripDestination> = emptyList()) =
        offlineNeeds(places, emptyList(), cities)

    private fun tiles(areas: List<OfflineArea>) = areas.sumOf { it.tiles }

    /** Что на самом деле предстоит скачать, если всё поместится. */
    private fun plan(needs: List<MapArea>) = planOfflineAreas(needs)!!.filter { it.tiles > 0 }

    private fun box(point: GeoPoint) = MapArea(point.lon, point.lat, point.lon, point.lat)

    @Test
    fun oldTripWithNearbyPlacesIsSavedAsBefore() {
        val places = listOf(cathedral, amberMuseum, zelenogradsk)
        val before = boundsOf(places)!!.withMargin()

        assertEquals(listOf(OfflineArea(before, offlineMaxZoom(before))), plan(needs(places)))
    }

    @Test
    fun distantCitiesAreSavedSeparatelyInFullDetail() {
        val timesSquare = GeoPoint(40.7580, -73.9855)
        val areas = planOfflineAreas(needs(listOf(timesSquare, GeoPoint(41.6900, 44.8080)), listOf(newYork, tbilisi)))!!

        assertEquals(2, areas.size)
        assertTrue(areas.all { it.maxZoom == OFFLINE_MAX_ZOOM })
        assertTrue(tiles(areas) < 200)
        assertTrue(areas.any { it.bounds.contains(box(timesSquare)) })
    }

    @Test
    fun cityWithoutPlacesGetsItsSurroundings() {
        val areas = planOfflineAreas(needs(listOf(GeoPoint(40.7580, -73.9855)), listOf(newYork, tbilisi)))!!

        // У Нью-Йорка место есть, поэтому его участок — вокруг места; у Тбилиси — 8 км во все стороны от центра.
        assertEquals(2, areas.size)
        val city = areas.single { it.bounds.contains(box(GeoPoint(tbilisi.lat, tbilisi.lon))) }.bounds
        assertEquals(16.0, (city.north - city.south) * 111.32, 0.01)

        val village = planOfflineAreas(needs(cities = listOf(city("Село", 55.0, 21.0, radiusKm = 0.5))))!!.single()
        assertEquals(6.0, (village.bounds.north - village.bounds.south) * 111.32, 0.01)
    }

    @Test
    fun startAloneDoesNotReplaceCitySurroundings() {
        val hotel = GeoPoint(tbilisi.lat + 0.01, tbilisi.lon)
        val needs = offlineNeeds(emptyList(), listOf(hotel), listOf(tbilisi))
        val area = planOfflineAreas(needs)!!.single()

        assertTrue(area.bounds.contains(box(hotel)))
        assertTrue(area.bounds.north - area.bounds.south >= 16 / 111.32 - 1e-9)
    }

    @Test
    fun citiesWithinReachShareOneArea() {
        val near = city("Зеленоградск", zelenogradsk.lat, zelenogradsk.lon, radiusKm = 5.0)
        assertEquals(1, plan(needs(listOf(cathedral), listOf(near))).size)
        // Рим и Флоренция — 230 км.
        val rome = city("Рим", 41.9, 12.5, 15.0)
        assertEquals(2, planOfflineAreas(needs(cities = listOf(rome, city("Флоренция", 43.77, 11.25, 10.0))))!!.size)
    }

    @Test
    fun budgetIsSharedSoThatEveryCityIsUseful() {
        val cities = List(12) { city("Город $it", 55.0, -170.0 + it * 25, radiusKm = 15.0) }
        val areas = planOfflineAreas(needs(cities = cities))!!

        assertEquals(12, areas.size)
        assertTrue(tiles(areas) <= OFFLINE_TILE_BUDGET)
        // На 14-й масштаб хватило не всем, но улицы видны в каждом городе.
        assertTrue(areas.any { it.maxZoom < OFFLINE_MAX_ZOOM })
        assertTrue(areas.all { it.maxZoom >= OFFLINE_MAX_ZOOM - 1 })
    }

    /** Калининград и Черняховск — 83 км, но вся полоса с дорогой помещается на 14-м масштабе. */
    @Test
    fun regionKeepsTheRoadBetweenTowns() {
        val places = listOf(cathedral, GeoPoint(54.6310, 21.8110))
        val before = boundsOf(places)!!.withMargin()

        assertEquals(listOf(OfflineArea(before, OFFLINE_MAX_ZOOM)), plan(needs(places)))
        // Карта, скачанная двумя островками, устаревшей от этого не становится.
        val islands = places.flatMap { planOfflineAreas(needs(listOf(it)))!! }
        assertTrue(islands.cover(needs(places)))
    }

    /** Полоса до Советска помещается только на 13-м: города внутри неё всё равно подробные. */
    @Test
    fun coarseRegionGetsDetailAroundPlaces() {
        val places = listOf(cathedral, GeoPoint(55.0810, 21.8880))
        val before = boundsOf(places)!!.withMargin()
        val areas = planOfflineAreas(needs(places))!!

        assertEquals(OfflineArea(before, offlineMaxZoom(before)), areas[0])
        assertEquals(13, areas[0].maxZoom)
        assertEquals(listOf(14 to 14, 14 to 14), areas.drop(1).map { it.minZoom to it.maxZoom })
        assertTrue(places.all { place -> areas.drop(1).any { it.bounds.contains(box(place)) } })
        assertTrue(tiles(areas) <= OFFLINE_TILE_BUDGET)
    }

    @Test
    fun nearTownsStayTogetherWhenTheThirdIsFarAway() {
        val near = listOf(cathedral, GeoPoint(54.6310, 21.8110))
        val areas = plan(needs(near + GeoPoint(40.7580, -73.9855)))

        assertEquals(2, areas.size)
        assertTrue(areas.any { it.bounds == boundsOf(near)!!.withMargin() })
        assertTrue(areas.all { it.maxZoom == OFFLINE_MAX_ZOOM })
    }

    @Test
    fun largeAreaDoesNotTakeDetailFromSmallOnes() {
        // Цепочка мест через всю область и одно место на другом краю света.
        val chain = List(9) { GeoPoint(54.4 + it * 0.1, 19.7 + it * 0.35) }
        val newYorkPlace = GeoPoint(40.7580, -73.9855)
        val areas = planOfflineAreas(needs(chain + newYorkPlace))!!

        assertEquals(OFFLINE_MAX_ZOOM, areas.single { it.bounds.contains(box(newYorkPlace)) }.maxZoom)
        val region = boundsOf(chain)!!.withMargin()
        assertTrue(areas.single { it.bounds == region }.maxZoom in OFFLINE_USEFUL_ZOOM until OFFLINE_MAX_ZOOM)
        assertTrue(tiles(areas) <= OFFLINE_TILE_BUDGET)
    }

    /** Целиком область заняла бы бюджет так, что далёким городам не хватило бы на 14-й масштаб. */
    @Test
    fun regionIsNotTakenWholeAtTheExpenseOfFarCities() {
        val towns = listOf(GeoPoint(54.4, 20.0), GeoPoint(55.04, 21.17))
        val far = List(8) { city("Город $it", 10.0, -150.0 + it * 15, radiusKm = 15.0) }
        val areas = plan(needs(towns, far))

        assertEquals(10, areas.size)
        assertTrue(areas.all { it.maxZoom == OFFLINE_MAX_ZOOM })
        // Без далёких городов та же область берётся целиком.
        assertTrue(plan(needs(towns)).any { it.bounds == boundsOf(towns)!!.withMargin() })
    }

    /** Участок может держать места двух областей: замена одной из них целой не должна терять другую. */
    @Test
    fun everyPlaceIsOnTheMap() {
        val trips = listOf(
            listOf(
                GeoPoint(4.8203, 81.3925), GeoPoint(4.7010, 81.4384), GeoPoint(3.0810, 81.0928), GeoPoint(5.2302, 83.2065),
                GeoPoint(5.0098, 82.1896), GeoPoint(3.7662, 81.0635), GeoPoint(3.1955, 83.1266),
            ),
            listOf(
                GeoPoint(2.8741, 163.3686), GeoPoint(5.2662, 164.7968), GeoPoint(3.9444, 164.6141), GeoPoint(5.6201, 162.6678),
                GeoPoint(4.9002, 165.0811), GeoPoint(2.8781, 162.5966), GeoPoint(4.7363, 162.6691),
            ),
        )
        for (places in trips) assertTrue(planOfflineAreas(needs(places))!!.cover(needs(places)))
    }

    /** Обзорные тайлы, общие для городов, скачиваются и считаются один раз. */
    @Test
    fun overviewIsNotRepeatedForEveryCity() {
        val paris = city("Париж", 48.8566, 2.3522, 15.0)
        val berlin = city("Берлин", 52.52, 13.405, 15.0)
        val areas = planOfflineAreas(needs(cities = listOf(paris, berlin)))!!

        assertEquals(0, areas[0].minZoom)
        val shared = areas[1].minZoom
        assertTrue(shared in 1..OFFLINE_USEFUL_ZOOM)
        assertEquals(tileCount(areas[0].bounds, shared - 1), tileCount(union(areas), shared - 1))
        assertTrue(tileCount(areas[0].bounds, shared) < tileCount(union(areas), shared))
    }

    private fun union(areas: List<OfflineArea>) = areas.map { it.bounds }.reduce { a, b ->
        MapArea(minOf(a.west, b.west), minOf(a.south, b.south), maxOf(a.east, b.east), maxOf(a.north, b.north))
    }

    @Test
    fun hopelesslyHeavyTripIsRefusedInAdvance() {
        // По тайлам шестьдесят городов поместились бы, но одни обзорные весят больше предела.
        fun cities(count: Int) = needs(cities = List(count) { city("$it", -40.0 + it % 5 * 20, -175.0 + it * 5.8, 5.0) })
        assertNull(planOfflineAreas(cities(60)))
        assertNotNull(planOfflineAreas(cities(10)))
    }

    @Test
    fun longRoadIsCutIntoPartsInsteadOfLosingDetail() {
        // Места через каждые 45 км на 2000 км: одним прямоугольником — только грубая карта.
        val road = List(45) { GeoPoint(45.0 + it * 0.3, 30.0 + it * 0.4) }
        val areas = planOfflineAreas(needs(road))!!

        assertTrue(areas.size > 1)
        assertTrue(areas.all { it.maxZoom >= OFFLINE_USEFUL_ZOOM })
        assertTrue(tiles(areas) <= OFFLINE_TILE_BUDGET)
        assertTrue(areas.cover(needs(road)))
    }

    @Test
    fun hopelesslyScatteredTripIsRefused() {
        val points = List(400) { GeoPoint(-60.0 + it / 20 * 6, -170.0 + it % 20 * 17) }
        assertNull(planOfflineAreas(needs(points)))
    }

    @Test
    fun placesAcrossTheAntimeridianAreOneNeighbourhoodInTwoParts() {
        val west = GeoPoint(-16.80, 179.95)
        val east = GeoPoint(-16.85, -179.95)
        val needs = needs(listOf(west, east))
        val areas = plan(needs)

        assertEquals(2, areas.size)
        assertTrue(areas.all { it.maxZoom == OFFLINE_MAX_ZOOM && it.bounds.east - it.bounds.west < 0.2 })
        assertTrue(areas.all { it.bounds.west >= -180 && it.bounds.east <= 180 && it.bounds.west < it.bounds.east })
        assertTrue(areas.cover(needs))
        // Окрестность города, пересекающая меридиан, тоже.
        val city = needs(cities = listOf(city("Тавеуни", -16.8, 179.99, 10.0)))
        assertEquals(2, planOfflineAreas(city)!!.size)
        assertTrue(planOfflineAreas(city)!!.cover(city))
    }

    @Test
    fun mapIsOutdatedWhenPlaceOrCityIsAdded() {
        val before = needs(listOf(cathedral))
        val saved = assertNotNull(planOfflineAreas(before))

        assertTrue(saved.cover(before))
        assertFalse(saved.cover(needs(listOf(cathedral, zelenogradsk))))
        assertFalse(saved.cover(needs(listOf(cathedral), listOf(tbilisi))))
        // В сохранённой окрестности города появилось место — обновлять нечего.
        val city = planOfflineAreas(needs(cities = listOf(tbilisi)))!!
        assertTrue(city.cover(needs(listOf(GeoPoint(41.70, 44.80)), listOf(tbilisi))))
    }

    /** Подробнее карту не пустил предел: обновление дало бы то же самое, предлагать его незачем. */
    @Test
    fun mapLeftCoarseByTheLimitIsNotOutdated() {
        val needs = needs(cities = listOf(newYork, tbilisi))
        val planned = planOfflineAreas(needs)!!

        assertTrue(planned.map { it.copy(maxZoom = 11) }.cover(needs))
        assertFalse(planned.map { it.copy(maxZoom = 10) }.cover(needs))
    }

    @Test
    fun oldMapOfHalfTheWorldIsOutdated() {
        // Так сохранялась поездка с далёкими городами раньше: один прямоугольник на шестом масштабе.
        val old = listOf(OfflineArea(MapArea(-80.0, 30.0, 50.0, 50.0), maxZoom = 6))
        assertFalse(old.cover(needs(cities = listOf(newYork, tbilisi))))
    }

    @Test
    fun smallDifferenceInStoredBoundsIsNotAChange() {
        val needs = needs(cities = listOf(tbilisi))
        val (west, south, east, north) = planOfflineAreas(needs)!!.single().bounds
        val stored = MapArea(west + 1e-9, south + 1e-9, east - 1e-9, north - 1e-9)
        assertTrue(listOf(OfflineArea(stored, OFFLINE_MAX_ZOOM)).cover(needs))
    }

    @Test
    fun nextStepTakesOnlyWhatFits() {
        val bounds = MapArea(0.0, 0.0, 0.1, 0.1)
        val areas = List(3) { OfflineArea(bounds, 12) }
        val goal = listOf(14, 14, 12)
        fun zooms(left: Long) = areas.nextStep(goal, listOf(1000L, 10L, 1L), left).map { it.maxZoom }

        assertEquals(listOf(13, 13, 12), zooms(left = 1_000_000))
        // На тяжёлый участок не хватает, лёгкий растёт, а третий своего уже достиг.
        assertEquals(listOf(12, 13, 12), zooms(left = 10_000))
        assertEquals(listOf(12, 12, 12), zooms(left = 0))
        // Грубее 12-го масштаба карта бесполезна: до него участки растут в любом случае.
        // Участок, у которого своё начинается с 14-го, до него ничего не скачивает.
        assertEquals(listOf(13), listOf(OfflineArea(bounds, 12, minZoom = 14)).nextStep(listOf(14), listOf(null), 0).map { it.maxZoom })
        assertEquals(listOf(12), listOf(OfflineArea(bounds, 11)).nextStep(listOf(14), listOf(1000L), 0).map { it.maxZoom })
    }

    /** В центре города подробный тайл бывает намного тяжелее предыдущего. */
    @Test
    fun priceOfNextStepHasMargin() {
        val area = OfflineArea(MapArea(0.0, 0.0, 0.1, 0.1), 12)
        val exact = tileCount(area.bounds, 13) * 1000
        fun zoom(left: Long) = listOf(area).nextStep(listOf(14), listOf(1000L), left).single().maxZoom

        assertEquals(12, zoom(exact * 14 / 10))
        assertEquals(13, zoom(exact * 15 / 10))
    }

    @Test
    fun regionGrowsOnlyWhenTownsWillGetTheirDetail() {
        val region = OfflineArea(MapArea(20.0, 54.0, 21.0, 55.0), 12)
        val town = OfflineArea(MapArea(20.4, 54.6, 20.45, 54.63), maxZoom = 12, minZoom = 15, isDetail = true)
        fun next(left: Long, zoom: Int = 12) =
            listOf(region.copy(maxZoom = zoom), town.copy(maxZoom = zoom)).nextStep(listOf(14, 14), listOf(1000L, null), left)
        val price = tileCount(region.bounds, 13) * 1500

        // Область стала подробнее: городу внутри неё этот масштаб отдельно не нужен.
        val grown = next(left = price * 100)
        assertEquals(listOf(13 to 0, 13 to 14), grown.map { it.maxZoom to it.minZoom })
        assertEquals(0, grown[1].tiles)
        // На область хватило бы, но городу не осталось бы на 14-й.
        val kept = next(left = price + 1000)
        assertEquals(listOf(12 to 0, 13 to 13), kept.map { it.maxZoom to it.minZoom })
    }
}
