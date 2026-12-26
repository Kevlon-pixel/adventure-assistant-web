package com.tripplanner.ui

import com.tripplanner.data.ApiException
import com.tripplanner.data.AreaRepository
import com.tripplanner.data.NetworkException
import com.tripplanner.data.isTemporary
import com.tripplanner.model.Area
import com.tripplanner.model.AreaStatus
import com.tripplanner.model.Destination
import com.tripplanner.res.Res
import com.tripplanner.res.area_error_busy
import com.tripplanner.res.area_error_request
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.base.uiText
import io.ktor.http.HttpStatusCode
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Что известно о загрузке мест города.
 *
 * @property area последний ответ сервера; null — его ещё не было
 * @property error почему не удалось узнать состояние; прежний [area] при этом остаётся
 * @property offline до сервера не достучаться
 */
data class AreaLoad(val area: Area? = null, val error: UiText? = null, val offline: Boolean = false) {
    val ready: Boolean get() = area?.status == AreaStatus.Ready

    /** Места ещё могут появиться сами, вмешательства пользователя не нужно. */
    val running: Boolean get() = !ready && error == null && area?.status != AreaStatus.Failed
}

/**
 * Следит за загрузкой мест выбранных городов: просит сервер начать её и опрашивает, пока места не
 * появятся. Связь пропала или сервер попросил подождать — пробует снова сам.
 */
internal class AreaWatcher(
    private val scope: CoroutineScope,
    private val areas: AreaRepository,
    private val publish: (key: String, load: AreaLoad) -> Unit,
) {
    private val jobs = mutableMapOf<String, Job>()

    /** Пока мастера нет на экране, сервер не опрашивается. */
    private val visible = MutableStateFlow(true)

    fun setVisible(value: Boolean) {
        visible.value = value
    }

    /** Следит ровно за этими городами: за новыми начинает, за убранными перестаёт. */
    fun watch(cities: List<Destination>) {
        val keys = cities.map { it.key }.toSet()
        (jobs.keys - keys).forEach { jobs.remove(it)?.cancel() }
        for (city in cities) if (city.key !in jobs) start(city)
    }

    /** Спрашивает о городе заново, не дожидаясь срока; неудавшуюся загрузку сервер начнёт снова. */
    fun restart(city: Destination) {
        jobs.remove(city.key)?.cancel()
        start(city)
    }

    private fun start(city: Destination) {
        publish(city.key, AreaLoad())
        jobs[city.key] = scope.launch { follow(city) }
    }

    private suspend fun follow(city: Destination) {
        var area: Area? = null
        while (true) {
            visible.first { it }
            val waitS = try {
                val fresh = area?.let { areas.area(it.id) } ?: areas.request(city)
                area = fresh
                publish(city.key, AreaLoad(fresh))
                if (fresh.status == AreaStatus.Ready || fresh.status == AreaStatus.Failed) return
                fresh.retryAfterS ?: 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val status = (e as? ApiException)?.status
                if (area != null && status == HttpStatusCode.NotFound.value) {
                    // Сервер эту загрузку больше не помнит — просим заново.
                    area = null
                    0
                } else {
                    publish(city.key, AreaLoad(area, e.areaError(), offline = e is NetworkException))
                    if (!e.isTemporary()) return
                    (e as? ApiException)?.retryAfterS ?: RETRY_S
                }
            }
            delay(waitS.coerceAtLeast(POLL_S) * 1000L)
        }
    }

    private fun Throwable.areaError(): UiText = when ((this as? ApiException)?.status) {
        // Частоту сервер ограничивает по разным причинам, и новые города — только одна из них.
        null, HttpStatusCode.TooManyRequests.value -> toUiText()
        HttpStatusCode.ServiceUnavailable.value -> uiText(Res.string.area_error_busy)
        else -> uiText(Res.string.area_error_request)
    }

    companion object {
        /** Как часто спрашивать о загрузке: она идёт от десятков секунд до нескольких минут. */
        const val POLL_S = 3

        /** Через сколько пробовать снова, когда сервер не отвечает и срока не назвал. */
        const val RETRY_S = 10
    }
}
