package com.tripplanner

import com.tripplanner.ui.CatalogViewModel
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Подгрузка каталога, пока его выдача меняется на сервере. */
class CatalogPagingTest : ScreenModelTest() {
    private fun page(numbers: IntRange, total: Int): Pair<HttpStatusCode, String> {
        val items = numbers.joinToString(",") {
            """{"id":"p-$it","name":"Место $it","category":"museum","lat":54.7,"lon":20.5,"visit_duration_min":60,
                "popularity":0.5,"images":[],"is_published":true}"""
        }
        return HttpStatusCode.OK to """{"items":[$items],"total":$total}"""
    }

    @Test
    fun placeRepeatedOnTheNextPageIsShownOnce() = runTest(dispatcher) {
        // Пока листали, в начало каталога добавили два места: вторая страница начинается
        // с двух уже показанных.
        val env = Env { call, _ ->
            when {
                !call.startsWith("GET /places") -> null
                "offset=60" in call -> page(59..62, total = 64)
                "offset=30" in call -> page(29..58, total = 64)
                "offset=0" in call -> page(1..30, total = 62)
                else -> null
            }
        }
        val model = CatalogViewModel(env.catalog, env.trips).tracked()
        model.await { it.places.items.size == 30 }

        model.loadMore()
        val second = model.await { it.places.items.size > 30 && !it.places.loading }.places
        assertEquals((1..58).map { "p-$it" }, second.items.map { it.id })
        assertTrue(second.canLoadMore)

        // Следующая страница отсчитывается от полученного с сервера, а не от показанного.
        model.loadMore()
        val all = model.await { it.places.items.size > 58 }.places
        assertEquals((1..62).map { "p-$it" }, all.items.map { it.id })
    }
}
