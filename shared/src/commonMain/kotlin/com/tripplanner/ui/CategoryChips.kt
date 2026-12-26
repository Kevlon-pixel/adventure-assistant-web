package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Category
import com.tripplanner.model.CategoryGroup
import com.tripplanner.model.byGroup
import com.tripplanner.res.Res
import com.tripplanner.res.category_group_city
import com.tripplanner.res.category_group_culture
import com.tripplanner.res.category_group_nature
import com.tripplanner.res.category_group_other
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
        CategoryGroup.City -> CityIcon
        CategoryGroup.Culture -> MuseumIcon
        CategoryGroup.Nature -> NatureIcon
        CategoryGroup.Other -> Icons.Default.Star
    }

/** Значок категории по её коду; у незнакомой — значок группы: категории заводит модератор. */
internal val Category.icon: ImageVector
    get() = when (slug) {
        "sight" -> CameraIcon
        "museum" -> MuseumIcon
        "castle" -> CastleIcon
        "architecture" -> CityIcon
        "religion" -> ChurchIcon
        "monument" -> FlagIcon
        "history" -> HistoryIcon
        "art" -> ArtIcon
        "park" -> ParkIcon
        "nature" -> NatureIcon
        "beach" -> BeachIcon
        "viewpoint" -> PanoramaIcon
        "entertainment" -> FunIcon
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        group.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        stringResource(group.title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (category in items) {
                        val chosen = category.slug in selected
                        FilterChip(
                            selected = chosen,
                            onClick = { onToggle(category.slug) },
                            label = { Text(category.name) },
                            leadingIcon = if (chosen) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }
}
