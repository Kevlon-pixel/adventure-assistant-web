package com.tripplanner.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Category
import com.tripplanner.model.byGroup
import com.tripplanner.res.Res
import com.tripplanner.res.categories_failed
import com.tripplanner.res.categories_slow
import com.tripplanner.res.interests_hint
import com.tripplanner.res.interests_title
import org.jetbrains.compose.resources.stringResource

/** Уже этого карточка не бывает. */
private val CARD_MIN_WIDTH = 156.dp
private val CARD_PADDING = 14.dp
private val GRID_GAP = 12.dp

/** Насколько можно уменьшить названия, чтобы самое длинное слово поместилось; иначе колонок станет меньше. */
private const val MIN_TITLE_SCALE = 0.85f

/** Шаг «Что интересно?»: категории крупными карточками по группам; можно не выбирать ничего. */
@Composable
internal fun InterestsStep(state: TripWizardState, model: TripWizardViewModel) {
    WizardPage(state, stringResource(Res.string.interests_title), model) { modifier ->
        WizardOptions(modifier) {
            Hint(stringResource(Res.string.interests_hint))
            val categories = state.categories.value
            if (categories == null) {
                SkeletonOrProblem(
                    problem = state.categories.problem(
                        Res.string.categories_slow, Res.string.categories_failed, model::loadCategories,
                    ),
                    resetKey = state.categories.attempt,
                ) { ChipsSkeleton(count = 8) }
            } else {
                val title = MaterialTheme.typography.titleSmall
                val longestWord = longestWordWidth(categories, title)
                for ((group, items) in categories.byGroup()) {
                    Text(
                        stringResource(group.title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                    CategoryGrid(items, state.interests, title, longestWord, model::toggleInterest)
                }
            }
        }
    }
}

/** Ширина самого длинного слова в названиях: названия приходят с сервера и заранее не известны. */
@Composable
private fun longestWordWidth(categories: List<Category>, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(categories, style, density) {
        val widest = categories.flatMap { it.name.split(' ') }.maxOfOrNull { measurer.measure(it, style, softWrap = false).size.width }
        // Точка запаса — на округление ширины колонок.
        with(density) { (widest ?: 0).toDp() } + 1.dp
    }
}

/** Карточки в несколько колонок. Слово в названии не рвётся: под [longestWord] подбираются колонки и размер текста. */
@Composable
private fun CategoryGrid(
    categories: List<Category>,
    selected: Set<String>,
    title: TextStyle,
    longestWord: Dp,
    onToggle: (String) -> Unit,
) {
    BoxWithConstraints {
        fun titleScale(columns: Int): Float =
            ((maxWidth - GRID_GAP * (columns - 1)) / columns - CARD_PADDING * 2) / longestWord
        // С крупным шрифтом карточке нужно больше места — колонок становится меньше.
        val most = (maxWidth / (CARD_MIN_WIDTH * LocalDensity.current.fontScale)).toInt().coerceIn(1, 4)
        val columns = (most downTo 2).firstOrNull { titleScale(it) >= MIN_TITLE_SCALE } ?: 1
        val style = title.copy(fontSize = title.fontSize * titleScale(columns).coerceAtMost(1f))
        Column(verticalArrangement = Arrangement.spacedBy(GRID_GAP)) {
            for (row in categories.chunked(columns)) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(GRID_GAP)) {
                    for (category in row) {
                        CategoryCard(
                            category,
                            title = style,
                            selected = category.slug in selected,
                            onToggle = { onToggle(category.slug) },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun CategoryCard(
    category: Category,
    title: TextStyle,
    selected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CardShape,
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border = if (selected) BorderStroke(2.dp, colors.primary) else null,
        modifier = modifier.clip(CardShape)
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() }),
    ) {
        Column(
            Modifier.heightIn(min = 104.dp).padding(CARD_PADDING),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                IconBadge(category.icon)
                if (selected) Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.primary)
            }
            Text(category.name, style = title)
        }
    }
}
