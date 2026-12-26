package com.tripplanner.ui.base

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Список, который подгружается страницами.
 *
 * @property error сбой первой страницы; сбой подгрузки сюда не попадает — уже показанное остаётся
 * @property attempt номер запроса: с каждым новым скелетон и его таймер начинаются заново
 */
data class PagedList<T>(
    val items: List<T> = emptyList(),
    val loading: Boolean = true,
    val error: UiText? = null,
    val attempt: Int = 0,
    val hasMore: Boolean = false,
) {
    val canLoadMore: Boolean get() = !loading && hasMore
}

/** Одна страница выдачи. */
data class Page<T>(val items: List<T>, val hasMore: Boolean)

/**
 * Поиск с подгрузкой страниц: общая часть каталога и списка пользователей.
 *
 * @param fetch запрашивает страницу; условия поиска читает сам из состояния своей модели
 * @param key чем строки отличаются друг от друга: выдача на сервере меняется между запросами, и
 *   следующая страница может начаться с уже показанного — второй раз оно в список не попадает
 * @param publish записывает новое состояние списка
 * @param onPageError сбой подгрузки следующей страницы — о нём сообщают всплывающей плашкой
 */
class PagedLoader<T>(
    private val scope: CoroutineScope,
    private val pageSize: Int,
    private val fetch: suspend (offset: Int, limit: Int) -> Page<T>,
    private val key: (T) -> Any,
    private val read: () -> PagedList<T>,
    private val publish: (PagedList<T>) -> Unit,
    private val onPageError: (Throwable) -> Unit,
) {
    private var job: Job? = null

    /** Сколько строк уже отдал сервер. Показанных может быть меньше: повторы убраны. */
    private var received = 0

    /** Начинает поиск заново. [debounce] — подождать, не наберёт ли пользователь ещё букву. */
    fun reload(debounce: Boolean = false) = load(offset = 0, debounce = debounce)

    fun loadMore() {
        if (read().canLoadMore) load(offset = received, debounce = false)
    }

    private fun load(offset: Int, debounce: Boolean) {
        // Новый запрос отменяет предыдущий: важен только ответ на последний ввод.
        job?.cancel()
        job = scope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            // Новый поиск: прежняя выдача убирается, на её месте до ответа — скелетон.
            // При подгрузке следующей страницы уже показанное остаётся.
            publish(
                if (offset == 0) PagedList(attempt = read().attempt + 1) else read().copy(loading = true),
            )
            try {
                val page = fetch(offset, pageSize)
                val before = if (offset == 0) emptyList() else read().items
                received = offset + page.items.size
                publish(
                    read().copy(
                        items = (before + page.items).distinctBy(key),
                        loading = false,
                        hasMore = page.hasMore,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (offset == 0) {
                    publish(read().copy(loading = false, error = e.toUiText()))
                } else {
                    publish(read().copy(loading = false))
                    onPageError(e)
                }
            }
        }
    }

    private companion object {
        // Пауза, чтобы не дёргать сервер на каждую набранную букву.
        const val SEARCH_DEBOUNCE_MS = 400L
    }
}
