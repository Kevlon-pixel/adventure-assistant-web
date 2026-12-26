package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.tripplanner.AppGraph
import com.tripplanner.res.Res
import com.tripplanner.res.action_save
import com.tripplanner.res.wizard_exit_leave
import com.tripplanner.res.wizard_exit_stay
import com.tripplanner.res.wizard_exit_text
import com.tripplanner.res.wizard_exit_title
import com.tripplanner.res.wizard_next
import com.tripplanner.res.wizard_progress
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * Мастер новой поездки: один вопрос на экран, «Назад» возвращает к предыдущему без потери выбора.
 *
 * @param onCreated поездка сохранена, её id
 */
@Composable
fun TripWizardScreen(
    onClose: () -> Unit,
    onCreated: (String) -> Unit,
    onOpenPlace: (String) -> Unit,
    model: TripWizardViewModel = viewModel {
        with(AppGraph.instance) {
            TripWizardViewModel(destinations, areas, catalog, trips, auth.currentInterests, createSavedStateHandle())
        }
    },
) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.closed) { if (state.closed) onClose() }
    LaunchedEffect(state.createdTripId) { state.createdTripId?.let(onCreated) }
    LifecycleStartEffect(model) {
        model.setVisible(true)
        onStopOrDispose { model.setVisible(false) }
    }
    // Системная кнопка «Назад» делает то же, что стрелка в шапке.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = !state.closed,
        onBackCompleted = model::back,
    )

    when (state.step) {
        WizardStep.Where -> WhereStep(state, model)
        WizardStep.When -> WhenStep(state, model)
        WizardStep.Start -> StartStep(state, model)
        WizardStep.Fill -> FillStep(state, model)
        WizardStep.Interests -> InterestsStep(state, model)
        WizardStep.Travel -> TravelStep(state, model)
        WizardStep.Plan -> PlanStep(state, model, onOpenPlace)
        WizardStep.Name -> NameStep(state, model)
    }

    if (state.confirmingExit) {
        AlertDialog(
            onDismissRequest = model::stay,
            title = { Text(stringResource(Res.string.wizard_exit_title)) },
            text = { Text(stringResource(Res.string.wizard_exit_text)) },
            confirmButton = {
                TextButton(onClick = model::leave) {
                    Text(stringResource(Res.string.wizard_exit_leave), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = model::stay) { Text(stringResource(Res.string.wizard_exit_stay)) }
            },
        )
    }
}

/** Шапка шага: возврат, вопрос и то, какой это шаг из скольких. */
@Composable
internal fun WizardHeader(state: TripWizardState, title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val number = state.steps.indexOf(state.step) + 1
    val total = state.steps.size
    val progress = stringResource(Res.string.wizard_progress, number, total)
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.heightIn(min = 56.dp).padding(start = 4.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton(onBack)
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() }
                    .keepWordsWhole(listOf(title), MaterialTheme.typography.titleLarge),
            )
            Text(
                "$number/$total",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics { contentDescription = progress },
            )
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val colors = MaterialTheme.colorScheme
            for (item in state.steps) {
                Box(
                    Modifier.weight(1f).height(4.dp)
                        .background(if (item <= state.step) colors.primary else colors.surfaceVariant, CircleShape),
                )
            }
        }
    }
}

/**
 * Переход к следующему шагу — главное действие экрана. Второе касание двойного нажатия приходится уже
 * на следующий вопрос, поэтому кнопка отвечает, только когда вопрос на экране чуть дольше такого касания.
 */
@Composable
internal fun WizardNextButton(state: TripWizardState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var ready by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.step, state.startCity, state.pickingDates, taps) {
        ready = false
        delay(DOUBLE_TAP_MS)
        ready = true
    }
    Button(
        onClick = {
            if (ready) {
                ready = false
                taps++
                onClick()
            }
        },
        enabled = state.canGoOn,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(
            stringResource(if (state.step == WizardStep.Name) Res.string.action_save else Res.string.wizard_next),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

private const val DOUBLE_TAP_MS = 300L

/** Порядковый номер города — тот же, что на карте. */
@Composable
internal fun CityNumber(number: Int) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        // Кружок растёт вместе со шрифтом, иначе крупная цифра в него не помещается.
        modifier = Modifier.size(28.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)),
    ) {
        Box(contentAlignment = Alignment.Center) { Text("$number", style = MaterialTheme.typography.labelLarge) }
    }
}
