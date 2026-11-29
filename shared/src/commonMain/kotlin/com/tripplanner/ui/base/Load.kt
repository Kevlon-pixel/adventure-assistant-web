package com.tripplanner.ui.base

/**
 * Состояние загрузки того, без чего экран показать нечего.
 *
 * Пока нет ни значения, ни ошибки — идёт загрузка, и экран рисует скелетон. [attempt]
 * растёт с каждой новой попыткой: по нему скелетон начинает отсчёт ожидания заново.
 */
data class Load<out T>(val value: T? = null, val error: UiText? = null, val attempt: Int = 0) {
    val loading: Boolean get() = value == null && error == null

    /** Новая попытка: прежние значение и ошибка сбрасываются. */
    fun retry(): Load<T> = Load(attempt = attempt + 1)

    fun failed(error: UiText): Load<T> = copy(error = error)
}

fun <T> Load<T>.ready(value: T): Load<T> = copy(value = value, error = null)
