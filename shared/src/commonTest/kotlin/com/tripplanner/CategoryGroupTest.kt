package com.tripplanner

import com.tripplanner.model.Category
import com.tripplanner.model.CategoryGroup
import com.tripplanner.model.byGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CategoryGroupTest {
    private fun category(id: Int, slug: String, group: String) = Category(id, slug, slug, 60, group)

    @Test
    fun categoriesAreSplitByGroupKeepingServerOrder() {
        val grouped = listOf(
            category(1, "sight", "city"),
            category(2, "museum", "culture"),
            category(3, "castle", "city"),
            category(4, "park", "nature"),
        ).byGroup()

        // Группы идут в своём порядке, категории внутри — как прислал сервер; пустых групп нет.
        assertEquals(listOf(CategoryGroup.City, CategoryGroup.Culture, CategoryGroup.Nature), grouped.map { it.first })
        assertEquals(listOf("sight", "castle"), grouped.first().second.map { it.slug })
    }

    @Test
    fun unknownGroupFallsIntoOther() {
        // Сервер завёл группу, о которой эта сборка не слышала, — категория не теряется.
        val grouped = listOf(category(1, "food", "gastronomy"), category(2, "misc", "other")).byGroup()

        assertEquals(CategoryGroup.Other, grouped.single().first)
        assertEquals(listOf("food", "misc"), grouped.single().second.map { it.slug })
        assertTrue(emptyList<Category>().byGroup().isEmpty())
    }
}
