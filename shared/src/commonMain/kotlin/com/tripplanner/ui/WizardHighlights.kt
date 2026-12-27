package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Place
import com.tripplanner.res.Res
import com.tripplanner.res.photo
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
import com.tripplanner.ui.kit.ButtonKind
import com.tripplanner.ui.kit.FieldError
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.bottomLine
import com.tripplanner.ui.kit.isHugeText
import com.tripplanner.ui.kit.topLine
import com.tripplanner.ui.kit.withHardSpaces
import org.jetbrains.compose.resources.stringResource

/** Блок нужен, пока есть что предложить или отменить. */
internal fun TripWizardState.showsHighlights(cityIndex: Int): Boolean =
    plan != null && (highlights(cityIndex).isNotEmpty() || included[cities[cityIndex].key].orEmpty().isNotEmpty())

/** Важные места города: предложенные сервером и уже добавленные пользователем. */
@Composable
internal fun Highlights(state: TripWizardState, cityIndex: Int, model: TripWizardViewModel, onOpenPlace: (String) -> Unit) {
    val offered = state.highlights(cityIndex)
    Column(Modifier.fillMaxWidth().padding(top = 20.dp).topLine().padding(top = 16.dp)) {
        Column(Modifier.padding(horizontal = ScreenPadding)) {
            RouteTitle(stringResource(Res.string.plan_highlights), Modifier.semantics { heading() }, RouteText.t2)
            if (offered.isNotEmpty()) {
                Hint(stringResource(if (state.includedFull) Res.string.plan_highlights_full else Res.string.plan_highlights_hint))
            }
        }
        for (added in state.included[state.cities[cityIndex].key].orEmpty()) AddedPlace(state, added, model, onOpenPlace)
        for (place in offered) OfferedPlace(state, place, onOpenPlace) { model.include(cityIndex, place) }
    }
}

/** Место блока: нажатие открывает его страницу. */
@Composable
private fun placeRow(id: String, onOpenPlace: (String) -> Unit): Modifier = Modifier.fillMaxWidth()
    .clickable(role = Role.Button) { onOpenPlace(id) }
    .bottomLine(ScreenPadding)
    .padding(horizontal = ScreenPadding, vertical = 12.dp)

@Composable
private fun OfferedPlace(state: TripWizardState, place: Place, onOpenPlace: (String) -> Unit, onAdd: () -> Unit) {
    Column(placeRow(place.id, onOpenPlace), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        @Composable
        fun photo() = place.imageUrl?.let {
            NetworkImage(
                url = LocalImageUrls.current.thumbnail(it),
                contentDescription = null,
                modifier = Modifier.size(88.dp).clip(RouteShapes.Control),
            )
        }

        @Composable
        fun text(modifier: Modifier) = Column(modifier) {
            RouteTitle(place.name, style = RouteText.t3)
            place.description?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it.withHardSpaces(),
                    style = RouteText.t5,
                    color = LocalRouteColors.current.mut,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // С крупным шрифтом рядом с фото остаётся по слову в строке.
        if (isHugeText) {
            photo()
            text(Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                photo()
                text(Modifier.weight(1f))
            }
        }
        if (place.id in state.suggestion?.refused.orEmpty()) {
            FieldError(
                stringResource(Res.string.plan_highlight_unplaced),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            return@Column
        }
        val spoken = stringResource(Res.string.plan_highlight_add_named, place.name)
        ChangeButton(
            state, place.id, stringResource(Res.string.plan_highlight_add), spoken, RouteIcons.Plus,
            enabled = !state.includedFull, onClick = onAdd,
        )
    }
}

/** Добавленное место: стоит ли оно в плане и как это отменить. */
@Composable
private fun AddedPlace(state: TripWizardState, place: IncludedPlace, model: TripWizardViewModel, onOpenPlace: (String) -> Unit) {
    val unplaced = place.id in state.plan?.unplacedPlaceIds.orEmpty()
    Column(placeRow(place.id, onOpenPlace), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            RouteTitle(place.name, style = RouteText.t3)
            Hint(stringResource(if (unplaced) Res.string.plan_highlight_unplaced else Res.string.plan_highlight_added))
        }
        val spoken = stringResource(Res.string.plan_highlight_cancel_named, place.name)
        ChangeButton(
            state, place.id, stringResource(Res.string.plan_highlight_cancel), spoken, RouteIcons.Close,
            onClick = { model.exclude(place.id) },
        )
    }
}

/** Кнопка места: пока план пересчитывается, на ней ход, а после неудачи над ней причина. */
@Composable
private fun ChangeButton(
    state: TripWizardState,
    placeId: String,
    text: String,
    spoken: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val change = state.change?.takeIf { it.placeId == placeId }
    change?.problem?.let { FieldError(it.resolve(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    RouteButton(
        text,
        onClick,
        Modifier.fillMaxWidth().semantics { contentDescription = spoken },
        ButtonKind.Second,
        icon,
        enabled = enabled && (change?.running == true || state.change?.running != true),
        busy = change?.running == true,
    )
}
