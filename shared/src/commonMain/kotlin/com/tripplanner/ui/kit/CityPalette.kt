package com.tripplanner.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/**
 * Цвета одного города.
 *
 * @property line линия, станция, метка на фоне экрана
 * @property onLine номер на станции
 * @property sign залитый указатель и шапка
 * @property onSign текст, значки и линия на указателе
 */
@Immutable
data class CityColors(val line: Color, val onLine: Color, val sign: Color, val onSign: Color)

/** Сколько цветов в палитре городов. */
internal const val CITY_SLOTS = 8

/**
 * Место города в палитре — от названия, а не от id: в каталоге у места известно только название.
 * FNV-1a от UTF-8 с подобранным начальным значением, старшие биты.
 */
fun citySlot(name: String): Int {
    var hash = 0x811C4E0Eu
    for (byte in name.trim().lowercase().replace('ё', 'е').encodeToByteArray()) {
        hash = (hash xor (byte.toInt() and 0xFF).toUInt()) * 0x01000193u
    }
    return ((hash shr 24) % CITY_SLOTS.toUInt()).toInt()
}

/** Какие цвета хорошо смотрятся после этого, в порядке предпочтения: без похожих и спорящих пар. */
private val GOOD_NEIGHBOURS = listOf(
    listOf(3, 2, 6), listOf(3, 6, 4), listOf(0, 4, 7), listOf(0, 6, 1, 5),
    listOf(2, 1, 7), listOf(3, 7), listOf(3, 0, 1), listOf(2, 4, 5),
)

/**
 * Места палитры для городов одной поездки по порядку. Город сохраняет свой цвет, если он сочетается
 * с предыдущим, иначе берёт первый ещё не занятый из сочетающихся.
 */
fun tripSlots(names: List<String>): List<Int> {
    val used = mutableListOf<Int>()
    for (name in names) {
        val own = citySlot(name)
        val good = used.lastOrNull()?.let { GOOD_NEIGHBOURS[it] }
        used += if (good == null || own in good) own else good.firstOrNull { it !in used } ?: good.first()
    }
    return used
}

/** Цвета города в каталоге и на общей карте; null — «Все города» или место без города. */
@Composable
fun cityColors(name: String?): CityColors {
    val colors = LocalRouteColors.current
    return remember(name, colors) { if (name.isNullOrBlank()) colors.noCity else colors.cities[citySlot(name)] }
}

/** Цвета городов внутри поездки и мастера, в порядке [names]: соседи не совпадают. */
@Composable
fun tripColors(names: List<String>): List<CityColors> {
    val colors = LocalRouteColors.current
    return remember(names, colors) { tripSlots(names).map { colors.cities[it] } }
}
