package com.tripplanner.ui

import com.tripplanner.model.GeoPoint
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn

// Форматы дат, длительностей, расстояний и склонение слов. Это правила русского языка,
// а не подписи: они записаны кодом и проверяются тестами, а не лежат в ресурсах — там
// выбор формы слова зависел бы от языка устройства, а не от языка приложения.

private val MONTHS_GENITIVE = listOf(
    "января", "февраля", "марта", "апреля", "мая", "июня",
    "июля", "августа", "сентября", "октября", "ноября", "декабря",
)
private val MONTHS = listOf(
    "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
    "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь",
)

/** Дни недели по порядку, с понедельника. */
internal val WEEKDAYS_SHORT = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

private const val DAY_MS = 86_400_000L

fun today(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** «1 мая» */
fun LocalDate.dayMonth(): String = "$day ${MONTHS_GENITIVE[month.ordinal]}"

/** «сб, 1 мая» */
fun LocalDate.weekdayDayMonth(): String = "${WEEKDAYS_SHORT[dayOfWeek.ordinal]}, ${dayMonth()}"

/** «Май 2027» */
fun LocalDate.monthYear(): String = "${MONTHS[month.ordinal]} $year"

/** «1–3 мая 2027», «30 апреля – 2 мая 2027», «1 мая 2027». */
fun formatDateRange(start: LocalDate, end: LocalDate): String = when {
    start == end -> "${start.dayMonth()} ${start.year}"
    start.year == end.year && start.month == end.month ->
        "${start.day}–${end.day} ${MONTHS_GENITIVE[end.month.ordinal]} ${end.year}"
    start.year == end.year -> "${start.dayMonth()} – ${end.dayMonth()} ${end.year}"
    else -> "${start.dayMonth()} ${start.year} – ${end.dayMonth()} ${end.year}"
}

/** То же без года — когда он уже назван рядом: «1–3 мая», «30 апреля – 2 мая». */
fun formatDayRange(start: LocalDate, end: LocalDate): String = when {
    start == end -> start.dayMonth()
    start.year == end.year && start.month == end.month -> "${start.day}–${end.dayMonth()}"
    else -> "${start.dayMonth()} – ${end.dayMonth()}"
}

/**
 * Момент времени из записи ISO 8601 по часам устройства: «29 ноября, 16:20».
 * null — запись не разобрать; тогда дата просто не показывается.
 */
fun formatMoment(iso: String, zone: TimeZone = TimeZone.currentSystemDefault()): String? {
    val local = runCatching { Instant.parse(iso).toLocalDateTime(zone) }.getOrNull() ?: return null
    return "${local.date.dayMonth()}, ${formatTime(local.time)}"
}

/** Дни поездки по порядку: индекс в списке — это номер дня, которым помечены пункты расписания. */
fun tripDays(start: LocalDate, end: LocalDate): List<LocalDate> =
    (0..start.daysUntil(end).coerceAtLeast(0)).map { start.plus(it, DateTimeUnit.DAY) }

// Выбор дат в Material 3 работает с миллисекундами UTC на начало суток.
fun LocalDate.toPickerMillis(): Long = toEpochDays() * DAY_MS

fun pickerMillisToDate(millis: Long): LocalDate = LocalDate.fromEpochDays((millis / DAY_MS).toInt())

/** «10:30»: секунды в расписании не нужны. */
fun formatTime(time: LocalTime): String =
    "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"

fun formatDuration(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0 -> "$rest мин"
        rest == 0 -> "$hours ч"
        else -> "$hours ч $rest мин"
    }
}

fun formatDurationSeconds(seconds: Double): String = formatDuration((seconds / 60).roundToInt().coerceAtLeast(1))

fun formatDistance(meters: Double): String =
    if (meters < 1000) {
        "${meters.roundToInt()} м"
    } else {
        val tenths = (meters / 100).roundToInt()
        if (tenths % 10 == 0 || tenths >= 1000) "${tenths / 10} км" else "${tenths / 10},${tenths % 10} км"
    }

/** Размер файла в мегабайтах: «0,5 МБ», «12,4 МБ», «120 МБ». */
fun formatBytes(bytes: Long): String {
    val tenths = (bytes / (1024.0 * 1024.0) * 10).roundToInt().coerceAtLeast(1)
    return if (tenths % 10 == 0 || tenths >= 1000) "${tenths / 10} МБ" else "${tenths / 10},${tenths % 10} МБ"
}

/** Координаты точки с точностью около метра: «54.70640, 20.51170». */
fun formatCoordinates(point: GeoPoint): String = "${fixed5(point.lat)}, ${fixed5(point.lon)}"

private fun fixed5(value: Double): String {
    val scaled = (abs(value) * 100_000).roundToLong()
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    return "$sign${scaled / 100_000}.${(scaled % 100_000).toString().padStart(5, '0')}"
}

/** «3 места», «1 место», «5 мест». */
fun placesCount(count: Int): String = counted(count, "место", "места", "мест")

/** «3 дня», «1 день», «5 дней». */
fun daysCount(count: Int): String = counted(count, "день", "дня", "дней")

/** «3 города», «1 город», «5 городов». */
fun citiesCount(count: Int): String = counted(count, "город", "города", "городов")

/** «1 331 485 жителей». */
fun residentsCount(count: Int): String {
    // Пробелы неразрывные: число не должно переноситься на другую строку посередине.
    val grouped = count.toString().reversed().chunked(3).joinToString("\u00A0").reversed()
    return grouped + counted(count, "житель", "жителя", "жителей").removePrefix("$count")
}

private fun counted(count: Int, one: String, few: String, many: String): String {
    val word = when {
        count % 100 in 11..14 -> many
        count % 10 == 1 -> one
        count % 10 in 2..4 -> few
        else -> many
    }
    return "$count $word"
}

// --- Часы работы ---

// Часы работы приходят в записи OpenStreetMap: «Tu-Su 10:00-18:00; Mo off».
private val HOURS_WORDS = mapOf(
    "Mo" to "пн", "Tu" to "вт", "We" to "ср", "Th" to "чт", "Fr" to "пт", "Sa" to "сб", "Su" to "вс",
    "Jan" to "янв", "Feb" to "фев", "Mar" to "мар", "Apr" to "апр", "May" to "май", "Jun" to "июн",
    "Jul" to "июл", "Aug" to "авг", "Sep" to "сен", "Oct" to "окт", "Nov" to "ноя", "Dec" to "дек",
    "PH" to "праздники", "off" to "выходной", "closed" to "выходной",
    "sunrise" to "восход", "sunset" to "закат",
)
private val HOURS_WORD = Regex("[A-Za-z]+")
private val HOURS_COMMA = Regex(",\\s*")
private const val ALL_DAY = "00:00-24:00"

/**
 * Часы работы по-русски, по правилу на строку: «Вт–вс 10:00–18:00», «Пн выходной».
 * Слова, которых нет в словаре, остаются как есть: запись бывает и с пояснениями.
 */
fun formatOpeningHours(raw: String): List<String> =
    raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { rule ->
        if (rule == "24/7") return@map "Круглосуточно"
        // Правило без дней недели действует каждый день.
        val daily = if (rule.first().isDigit()) "Mo-Su $rule" else rule
        daily
            .replace("Mo-Su", "ежедневно")
            .replace(ALL_DAY, "круглосуточно")
            .replace(HOURS_WORD) { word -> HOURS_WORDS[word.value] ?: word.value }
            .replace("-", "–")
            .replace(HOURS_COMMA, ", ")
            .replaceFirstChar { it.uppercase() }
    }

/** Номера телефонов из одной строки: в каталоге их бывает несколько через «;». */
fun splitPhones(raw: String): List<String> = raw.split(';', ',').map { it.trim() }.filter { it.isNotEmpty() }

/** Адрес для набора номера: только цифры и ведущий плюс. */
fun phoneUri(phone: String): String = "tel:" + phone.filter { it.isDigit() || it == '+' }
