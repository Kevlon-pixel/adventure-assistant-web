package com.tripplanner.data

// Пределы сервера: строку, которая в них не укладывается, он не примет.

/** Длина названия поездки в символах. */
const val MAX_TRIP_TITLE_LENGTH = 200

/** Длина текста заметки в символах. */
const val MAX_NOTE_TEXT_LENGTH = 20_000

/** Дней в поездке: номер дня пункта — от 0 до 365. */
const val MAX_TRIP_DAYS = 366

/** Длина названия города: и в поиске, и у точки, которую пользователь назвал сам. */
const val MAX_DESTINATION_NAME_LENGTH = 200

/** Длина названия точки старта: отеля, своей подписи или адреса. */
const val MAX_START_NAME_LENGTH = 300

/**
 * Число символов Unicode. Сервер считает их, а не единицы UTF-16: эмодзи для него — один
 * символ, а [String.length] даёт два.
 */
fun String.symbolCount(): Int = length - (1 until length).count { this[it].isLowSurrogate() && this[it - 1].isHighSurrogate() }

/** Первые [max] символов Unicode: суррогатная пара не разрывается. */
fun String.takeSymbols(max: Int): String {
    var end = 0
    var taken = 0
    while (end < length && taken < max) {
        end += if (this[end].isHighSurrogate() && end + 1 < length && this[end + 1].isLowSurrogate()) 2 else 1
        taken++
    }
    return substring(0, end)
}

/**
 * Что останется в поле ввода с пределом [max], если пользователь меняет [old] на [new].
 *
 * Обрезается только вставленный кусок: уже набранное после него не пропадает. Текст,
 * сохранённый длиннее предела, сам не укорачивается — его можно только сокращать.
 */
fun limitInput(old: String, new: String, max: Int): String {
    val length = new.symbolCount()
    if (length <= max || length < old.symbolCount()) return new
    val before = old.commonPrefixWith(new)
    val after = old.drop(before.length).commonSuffixWith(new.drop(before.length))
    val room = max - before.symbolCount() - after.symbolCount()
    if (room <= 0) return old
    val inserted = new.substring(before.length, new.length - after.length)
    return before + inserted.takeSymbols(room) + after
}
