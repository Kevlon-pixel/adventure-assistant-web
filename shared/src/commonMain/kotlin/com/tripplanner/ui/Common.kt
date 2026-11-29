package com.tripplanner.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.tripplanner.data.AppGraph
import com.tripplanner.data.isLocalPhoto
import com.tripplanner.model.GeoPoint
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn

private val MONTHS_GENITIVE = listOf(
    "января", "февраля", "марта", "апреля", "мая", "июня",
    "июля", "августа", "сентября", "октября", "ноября", "декабря",
)
private val WEEKDAYS_SHORT = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

private const val DAY_MS = 86_400_000L

fun today(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

fun parseDate(iso: String): LocalDate = LocalDate.parse(iso)

/** «1 мая» */
fun LocalDate.dayMonth(): String = "$day ${MONTHS_GENITIVE[month.ordinal]}"

/** «сб, 1 мая» */
fun LocalDate.weekdayDayMonth(): String = "${WEEKDAYS_SHORT[dayOfWeek.ordinal]}, ${dayMonth()}"

/** «1–3 мая 2027», «30 апреля – 2 мая 2027», «1 мая 2027». */
fun formatDateRange(start: LocalDate, end: LocalDate): String = when {
    start == end -> "${start.dayMonth()} ${start.year}"
    start.year == end.year && start.month == end.month ->
        "${start.day}–${end.day} ${MONTHS_GENITIVE[end.month.ordinal]} ${end.year}"
    start.year == end.year -> "${start.dayMonth()} – ${end.dayMonth()} ${end.year}"
    else -> "${start.dayMonth()} ${start.year} – ${end.dayMonth()} ${end.year}"
}

/** Дни поездки по порядку: индекс в списке — это номер дня, которым помечены пункты расписания. */
fun tripDays(start: LocalDate, end: LocalDate): List<LocalDate> =
    (0..start.daysUntil(end).coerceAtLeast(0)).map { start.plus(it, DateTimeUnit.DAY) }

// Выбор дат в Material 3 работает с миллисекундами UTC на начало суток.
fun LocalDate.toPickerMillis(): Long = toEpochDays() * DAY_MS

fun pickerMillisToDate(millis: Long): LocalDate = LocalDate.fromEpochDays((millis / DAY_MS).toInt())

/** «10:30» из «10:30:00». */
fun formatTime(time: String): String = time.take(5)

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
fun placesCount(count: Int): String {
    val word = when {
        count % 100 in 11..14 -> "мест"
        count % 10 == 1 -> "место"
        count % 10 in 2..4 -> "места"
        else -> "мест"
    }
    return "$count $word"
}

/**
 * Ссылки на загруженные фотографии сервер отдаёт относительными (/media/...),
 * а на внешние (Викисклад) — полными. Относительные дополняются адресом сервера.
 */
fun resolveImageUrl(url: String): String = when {
    // Снимок, ещё не загруженный на сервер, показывается из файла на устройстве.
    isLocalPhoto(url) -> AppGraph.instance.photos.displayUrl(url)
    url.startsWith("/") -> AppGraph.instance.session.serverUrl + url
    else -> url
}

/**
 * Адрес уменьшенной картинки для списков. Викисклад отдаёт изображение нужной ширины
 * по параметру width — незачем качать большую фотографию ради миниатюры.
 */
fun thumbnailUrl(url: String): String = resolveImageUrl(url).replace(WIKIMEDIA_FULL_WIDTH, WIKIMEDIA_THUMB_WIDTH)

private const val WIKIMEDIA_FULL_WIDTH = "?width=1000"
private const val WIKIMEDIA_THUMB_WIDTH = "?width=300"

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
    }
}

/** Показывает сообщение во всплывающей плашке и сообщает, что оно показано. */
@Composable
fun MessageEffect(message: String?, snackbar: SnackbarHostState, onShown: () -> Unit) {
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onShown()
        }
    }
}

/**
 * Отступы для экранов-вкладок: системную панель навигации снизу уже учёл каркас главного экрана,
 * а верхнюю панель состояния учитывает сама шапка вкладки.
 */
val TabInsets = WindowInsets(0, 0, 0, 0)
