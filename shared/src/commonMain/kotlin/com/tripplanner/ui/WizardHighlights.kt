package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Place
import com.tripplanner.res.Res
import com.tripplanner.res.plan_highlight_add
import com.tripplanner.res.plan_highlight_add_named
import com.tripplanner.res.plan_highlight_added
import com.tripplanner.res.plan_highlight_cancel
import com.tripplanner.res.plan_highlight_cancel_named
import com.tripplanner.res.plan_highlight_unplaced
import com.tripplanner.res.plan_highlights
import com.tripplanner.res.plan_highlights_full
import com.tripplanner.res.plan_highlights_hint
import com.tripplanner.ui.base.resolve
import org.jetbrains.compose.resources.stringResource

/** Блок нужен, пока есть что предложить или отменить. */
internal fun TripWizardState.showsHighlights(cityIndex: Int): Boolean =
    plan != null && (highlights(cityIndex).isNotEmpty() || included[cities[cityIndex].key].orEmpty().isNotEmpty())

/** Важные места города: предложенные сервером и уже добавленные пользователем. */
@Composable
internal fun Highlights(state: TripWizardState, cityIndex: Int, model: TripWizardViewModel, onOpenPlace: (String) -> Unit) {
    val offered = state.highlights(cityIndex)
    ContentCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(Res.string.plan_highlights),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                if (offered.isNotEmpty()) {
                    Hint(stringResource(if (state.includedFull) Res.string.plan_highlights_full else Res.string.plan_highlights_hint))
                }
            }
            for (added in state.included[state.cities[cityIndex].key].orEmpty()) AddedPlace(state, added, model, onOpenPlace)
            for (place in offered) OfferedPlace(state, place, onOpenPlace) { model.include(cityIndex, place) }
        }
    }
}

@Composable
private fun OfferedPlace(state: TripWizardState, place: Place, onOpenPlace: (String) -> Unit, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onOpenPlace(place.id) }.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            place.imageUrl?.let {
                NetworkImage(
                    url = LocalImageUrls.current.thumbnail(it),
                    contentDescription = null,
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(place.name, style = MaterialTheme.typography.titleMedium)
                place.description?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (place.id in state.suggestion?.refused.orEmpty()) {
            Text(
                stringResource(Res.string.plan_highlight_unplaced),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            return@Column
        }
        val spoken = stringResource(Res.string.plan_highlight_add_named, place.name)
        ChangeButton(state, place.id, stringResource(Res.string.plan_highlight_add), spoken, enabled = !state.includedFull, onClick = onAdd)
    }
}

/** Добавленное место: стоит ли оно в плане и как это отменить. */
@Composable
private fun AddedPlace(state: TripWizardState, place: IncludedPlace, model: TripWizardViewModel, onOpenPlace: (String) -> Unit) {
    val unplaced = place.id in state.plan?.unplacedPlaceIds.orEmpty()
    Column(Modifier.fillMaxWidth().clickable { onOpenPlace(place.id) }.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(place.name, style = MaterialTheme.typography.titleMedium)
        Hint(stringResource(if (unplaced) Res.string.plan_highlight_unplaced else Res.string.plan_highlight_added))
        val spoken = stringResource(Res.string.plan_highlight_cancel_named, place.name)
        ChangeButton(state, place.id, stringResource(Res.string.plan_highlight_cancel), spoken, onClick = { model.exclude(place.id) })
    }
}

/** Кнопка места: пока план пересчитывается, вместо неё ход, а после неудачи над ней причина. */
@Composable
private fun ChangeButton(
    state: TripWizardState,
    placeId: String,
    text: String,
    spoken: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val change = state.change?.takeIf { it.placeId == placeId }
    change?.problem?.let {
        Text(
            it.resolve(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (change?.running == true) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        } else {
            TextButton(
                onClick = onClick,
                enabled = enabled && state.change?.running != true,
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier.semantics { contentDescription = spoken },
            ) { Text(text) }
        }
    }
}
