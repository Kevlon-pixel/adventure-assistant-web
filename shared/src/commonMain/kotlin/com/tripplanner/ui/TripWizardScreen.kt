package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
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
import com.tripplanner.res.next_city_days
import com.tripplanner.res.next_city_start
import com.tripplanner.res.next_dates
import com.tripplanner.res.next_fill
import com.tripplanner.res.next_interests
import com.tripplanner.res.next_name
import com.tripplanner.res.next_plan
import com.tripplanner.res.next_start
import com.tripplanner.res.next_travel
import com.tripplanner.res.wizard_exit_leave
import com.tripplanner.res.wizard_exit_stay
import com.tripplanner.res.wizard_exit_text
import com.tripplanner.res.wizard_exit_title
import com.tripplanner.res.wizard_next
import com.tripplanner.res.wizard_progress
import com.tripplanner.res.wizard_step_of
import com.tripplanner.ui.kit.CityColors
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.NumberDisc
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.isHugeText
import com.tripplanner.ui.kit.tripColors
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
        RouteDialog(
            title = stringResource(Res.string.wizard_exit_title),
            text = stringResource(Res.string.wizard_exit_text),
            onDismiss = model::stay,
            confirm = DialogAction(stringResource(Res.string.wizard_exit_leave), danger = true, onClick = model::leave),
            dismiss = DialogAction(stringResource(Res.string.wizard_exit_stay), onClick = model::stay),
        )
    }
}

/** Шапка шага: возврат, вопрос и то, какой это шаг из скольких. */
@Composable
internal fun WizardHeader(state: TripWizardState, title: String, onBack: () -> Unit) {
    val number = state.steps.indexOf(state.step) + 1
    val total = state.steps.size
    RouteHeader(
        title = title,
        onBack = onBack,
        actions = {
            // С крупным шрифтом место нужнее вопросу: номер виден и на линии.
            if (!isHugeText) {
                // На оси заголовка и кнопки «Назад».
                val line = with(LocalDensity.current) { RouteText.t5.lineHeight.toDp() }
                Text(
                    stringResource(Res.string.wizard_step_of, number, total),
                    style = RouteText.t5,
                    color = LocalRouteColors.current.mut,
                    maxLines = 1,
                    modifier = Modifier.padding(top = (22.dp - line / 2).coerceAtLeast(0.dp), end = 12.dp).clearAndSetSemantics {},
                )
            }
        },
        below = { StepLine(number, total) },
    )
}

/** Линия шагов: пройденные залиты, нынешний с номером, будущие — кольцами. */
@Composable
private fun StepLine(number: Int, total: Int) {
    val colors = LocalRouteColors.current
    val progress = stringResource(Res.string.wizard_progress, number, total)
    Row(
        Modifier.padding(start = ScreenPadding, end = ScreenPadding, bottom = 10.dp).fillMaxWidth().height(26.dp)
            .clearAndSetSemantics { contentDescription = progress }
            .drawBehind {
                val inset = STEP_DOT.toPx() / 2
                val length = size.width - inset * 2
                fun line(color: Color, part: Float) = drawLine(
                    color, Offset(inset, center.y), Offset(inset + length * part, center.y), strokeWidth = 3.dp.toPx(),
                )
                line(colors.line, 1f)
                if (total > 1) line(colors.act, (number - 1f) / (total - 1))
            },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (step in 1..total) {
            when {
                step == number -> NumberDisc(step, CityColors(colors.act, colors.onAct, colors.act, colors.onAct))
                step < number -> Box(Modifier.size(STEP_DOT).background(colors.act, CircleShape))
                else -> Box(Modifier.size(STEP_DOT).background(colors.bg, CircleShape).border(2.5.dp, colors.line, CircleShape))
            }
        }
    }
}

private val STEP_DOT = 10.dp

/**
 * Переход к следующему шагу — главное действие экрана; подпись говорит, что откроется. Второе касание двойного нажатия приходится уже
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
    RouteButton(
        text = state.nextScreen.label(),
        onClick = {
            if (ready) {
                ready = false
                taps++
                onClick()
            }
        },
        enabled = state.canGoOn,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun NextScreen?.label(): String = when (this) {
    null -> stringResource(Res.string.wizard_next)
    NextScreen.Save -> stringResource(Res.string.action_save)
    NextScreen.CityDays -> stringResource(Res.string.next_city_days)
    is NextScreen.CityStart -> stringResource(Res.string.next_city_start, city.name)
    is NextScreen.Step -> stringResource(
        when (step) {
            WizardStep.Where -> Res.string.wizard_next
            WizardStep.When -> Res.string.next_dates
            WizardStep.Start -> Res.string.next_start
            WizardStep.Fill -> Res.string.next_fill
            WizardStep.Interests -> Res.string.next_interests
            WizardStep.Travel -> Res.string.next_travel
            WizardStep.Plan -> Res.string.next_plan
            WizardStep.Name -> Res.string.next_name
        },
    )
}

private const val DOUBLE_TAP_MS = 300L

/** Цвета городов мастера по порядку: те же, что получит поездка. */
internal val TripWizardState.cityPalette: List<CityColors>
    @Composable get() = tripColors(cities.map { it.name })
