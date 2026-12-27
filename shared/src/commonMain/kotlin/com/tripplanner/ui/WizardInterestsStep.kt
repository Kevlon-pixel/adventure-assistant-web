package com.tripplanner.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tripplanner.res.Res
import com.tripplanner.res.categories_failed
import com.tripplanner.res.categories_slow
import com.tripplanner.res.interests_hint
import com.tripplanner.res.interests_title
import org.jetbrains.compose.resources.stringResource

/** Шаг «Что интересно?»: категории по группам; можно не выбирать ничего. */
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
                CategoryGroupChips(categories, state.interests, model::toggleInterest, Modifier.padding(top = 4.dp))
            }
        }
    }
}
