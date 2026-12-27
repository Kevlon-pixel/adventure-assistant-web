package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_done
import com.tripplanner.res.duration_hours
import com.tripplanner.res.duration_less_hours
import com.tripplanner.res.duration_less_minutes
import com.tripplanner.res.duration_minutes
import com.tripplanner.res.duration_more_hours
import com.tripplanner.res.duration_more_minutes
import com.tripplanner.res.duration_shift
import com.tripplanner.res.duration_title
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.RouteCheckRow
import com.tripplanner.ui.kit.RouteChip
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteStepper
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.expressions.dsl.const

/** Сколько минут можно провести в одном месте: от 5 минут до 12 часов. */
private val VISIT_RANGE_MIN = 5..12 * 60

/** Шаг точной настройки в минутах. */
private const val VISIT_STEP_MIN = 5

/** Время, которое выбирают чаще всего: одно нажатие вместо настройки. */
private val QUICK_VISITS = listOf(30, 60, 90, 120, 180, 240)

/** С чего начинается выбор у места без времени посещения. */
private const val DEFAULT_VISIT_MIN = 60

/**
 * Выбор времени посещения: частые варианты и точная настройка в часах и минутах.
 *
 * @param minutes нынешнее время; null — не задано
 * @param askShift спросить, сдвигать ли следующие места дня; без вопроса в [onConfirm] приходит false
 */
@Composable
fun DurationDialog(
    minutes: Int?,
    askShift: Boolean,
    onConfirm: (minutes: Int, shift: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by rememberSaveable { mutableIntStateOf((minutes ?: DEFAULT_VISIT_MIN).coerceIn(VISIT_RANGE_MIN)) }
    var shift by rememberSaveable { mutableStateOf(true) }
    fun step(delta: Int): (() -> Unit)? = changeVisit(chosen, delta)?.let { changed -> { chosen = changed } }
    RouteDialog(
        title = stringResource(Res.string.duration_title),
        onDismiss = onDismiss,
        confirm = DialogAction(stringResource(Res.string.action_done)) { onConfirm(chosen, askShift && shift) },
        dismiss = DialogAction(stringResource(Res.string.action_cancel), onClick = onDismiss),
    ) {
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in QUICK_VISITS) {
                RouteChip(formatDuration(option), option == chosen, { chosen = option }, role = Role.RadioButton)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RouteStepper(
                text = stringResource(Res.string.duration_hours, chosen / 60),
                lessLabel = stringResource(Res.string.duration_less_hours),
                moreLabel = stringResource(Res.string.duration_more_hours),
                onLess = step(-60),
                onMore = step(60),
                modifier = Modifier.fillMaxWidth(),
            )
            RouteStepper(
                text = stringResource(Res.string.duration_minutes, chosen % 60),
                lessLabel = stringResource(Res.string.duration_less_minutes, VISIT_STEP_MIN),
                moreLabel = stringResource(Res.string.duration_more_minutes, VISIT_STEP_MIN),
                onLess = step(-VISIT_STEP_MIN),
                onMore = step(VISIT_STEP_MIN),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (askShift) RouteCheckRow(stringResource(Res.string.duration_shift), shift, { shift = it })
    }
}

/**
 * Время посещения после шага настройки; null — оно вышло бы за [VISIT_RANGE_MIN].
 * Минуты встают на ближайшее деление шкалы: после 47 идёт 50, а не 52.
 */
internal fun changeVisit(minutes: Int, delta: Int): Int? {
    val changed = when (delta) {
        VISIT_STEP_MIN -> (minutes / VISIT_STEP_MIN + 1) * VISIT_STEP_MIN
        -VISIT_STEP_MIN -> (minutes - 1) / VISIT_STEP_MIN * VISIT_STEP_MIN
        else -> minutes + delta
    }
    return changed.takeIf { it in VISIT_RANGE_MIN }
}
