package com.tripplanner.map

import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import io.ktor.http.encodeURLParameter
import kotlin.math.abs
import kotlin.math.roundToLong

/** Картографическое приложение, в котором можно открыть точку, чтобы проложить до неё путь. */
enum class ExternalMap { Yandex, TwoGis, Google }

/**
 * Адрес точки на сайте карт. Ссылка обычная, веб-адресом: если приложение этих карт
 * установлено, система откроет её в нём, если нет — в браузере.
 */
fun ExternalMap.pointUrl(point: GeoPoint): String {
    val lat = coordinate(point.lat)
    val lon = coordinate(point.lon)
    return when (this) {
        // У Яндекса и 2ГИС первой идёт долгота, у Google — широта.
        ExternalMap.Yandex -> "https://yandex.ru/maps/?pt=$lon,$lat&z=$POINT_ZOOM&l=map"
        ExternalMap.TwoGis -> "https://2gis.ru/geo/$lon,$lat?m=$lon,$lat/$POINT_ZOOM"
        ExternalMap.Google -> "https://www.google.com/maps/search/?api=1&query=$lat,$lon"
    }
}

/**
 * Поиск места по названию на сайте карт: там видны его оценки и отзывы. Точка с одними
 * координатами их не показывает. Место находит сам сайт, поэтому может открыться и список похожих.
 *
 * @return null — у места нет названия, искать нечего
 */
fun ExternalMap.searchUrl(place: Place): String? {
    val name = place.name.trim().ifEmpty { return null }
    val center = "${coordinate(place.lon)},${coordinate(place.lat)}"
    return when (this) {
        // Где искать, задаёт центр карты. Адрес в запросе увёл бы от самого места к дому.
        ExternalMap.Yandex -> "https://yandex.ru/maps/?ll=$center&z=$POINT_ZOOM&text=${name.encodeURLParameter()}"
        ExternalMap.TwoGis -> "https://2gis.ru/search/${name.encodeURLParameter()}?m=$center/$POINT_ZOOM"
        // Центра карты в этой ссылке Google нет: где искать, задаёт город. Адрес — только без города:
        // с ним вместо достопримечательности открывается дом, у которого отзывов нет.
        ExternalMap.Google -> {
            val area = listOfNotNull(place.city, place.address).map { it.trim() }.firstOrNull { it.isNotEmpty() }
            val query = listOfNotNull(name, area).joinToString()
            "https://www.google.com/maps/search/?api=1&query=${query.encodeURLParameter()}"
        }
    }
}

private const val POINT_ZOOM = 17

// Шесть знаков после точки — около десяти сантиметров. Число собирается вручную: обычное
// преобразование для малых значений даёт запись вида «1.0E-5», которую сайты карт не понимают.
private const val COORDINATE_SCALE = 1_000_000L

private fun coordinate(value: Double): String {
    val scaled = (abs(value) * COORDINATE_SCALE).roundToLong()
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    val fraction = (scaled % COORDINATE_SCALE).toString().padStart(6, '0')
    return "$sign${scaled / COORDINATE_SCALE}.$fraction"
}
