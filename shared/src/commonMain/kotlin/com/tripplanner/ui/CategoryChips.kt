package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Category
import com.tripplanner.model.CategoryGroup
import com.tripplanner.model.byGroup
import com.tripplanner.res.Res
import com.tripplanner.res.category_group_city
import com.tripplanner.res.category_group_culture
import com.tripplanner.res.category_group_nature
import com.tripplanner.res.category_group_other
import com.tripplanner.ui.kit.RouteChip
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

val CategoryGroup.title: StringResource
    get() = when (this) {
        CategoryGroup.City -> Res.string.category_group_city
        CategoryGroup.Culture -> Res.string.category_group_culture
        CategoryGroup.Nature -> Res.string.category_group_nature
        CategoryGroup.Other -> Res.string.category_group_other
    }

internal val CategoryGroup.icon: ImageVector
    get() = when (this) {
        CategoryGroup.City -> RouteIcons.Architecture
        CategoryGroup.Culture -> RouteIcons.Museum
        CategoryGroup.Nature -> RouteIcons.Nature
        CategoryGroup.Other -> RouteIcons.Sight
    }

/** Значок категории по её коду; у незнакомой — значок группы: категории заводит модератор. */
internal val Category.icon: ImageVector
    get() = when (slug) {
        "sight" -> RouteIcons.Sight
        "museum" -> RouteIcons.Museum
        "castle" -> RouteIcons.Castle
        "architecture" -> RouteIcons.Architecture
        "religion" -> RouteIcons.Temple
        "monument" -> RouteIcons.Monument
        "history" -> RouteIcons.History
        "art" -> RouteIcons.Art
        "park" -> RouteIcons.Park
        "nature" -> RouteIcons.Nature
        "beach" -> RouteIcons.Beach
        "viewpoint" -> RouteIcons.Viewpoint
        "entertainment" -> RouteIcons.Fun
        else -> knownGroup.icon
    }

/**
 * Выбор категорий: интересы в профиле, фильтр каталога. Категории
 * разложены по группам с подписью: в сплошном списке из полутора десятков вариантов
 * нужный легко пропустить, а три-четыре в группе видны сразу.
 *
 * @param selected slug'и выбранных категорий
 */
@Composable
internal fun CategoryGroupChips(
    categories: List<Category>,
    selected: Collection<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((group, items) in categories.byGroup()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(group.title), Modifier.semantics { heading() }, style = RouteText.t4Bold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (category in items) {
                        RouteChip(category.name, category.slug in selected, { onToggle(category.slug) })
                    }
                }
            }
        }
    }
}
