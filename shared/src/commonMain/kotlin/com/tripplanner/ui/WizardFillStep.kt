package com.tripplanner.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Pace
import com.tripplanner.model.TravelProfile
import com.tripplanner.res.Res
import com.tripplanner.res.fill_auto
import com.tripplanner.res.fill_auto_hint
import com.tripplanner.res.fill_auto_no_city
import com.tripplanner.res.fill_auto_offline
import com.tripplanner.res.fill_auto_too_long
import com.tripplanner.res.fill_manual
import com.tripplanner.res.fill_manual_hint
import com.tripplanner.res.fill_title
import com.tripplanner.res.pace_intense_hint
import com.tripplanner.res.pace_normal_hint
import com.tripplanner.res.pace_relaxed_hint
import com.tripplanner.res.profile_car_hint
import com.tripplanner.res.profile_foot_hint
import com.tripplanner.res.travel_pace
import com.tripplanner.res.travel_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Шаг «Как заполнить поездку?»: приложение подберёт места или пользователь добавит их сам. */
@Composable
internal fun FillStep(state: TripWizardState, model: TripWizardViewModel) {
    WizardPage(state, stringResource(Res.string.fill_title), model) { modifier ->
        WizardOptions(modifier) {
            val problem = state.autoFillProblem
            ChoiceCard(
                icon = Icons.Default.Star,
                title = stringResource(Res.string.fill_auto),
                text = when (problem) {
                    AutoFillProblem.NoCity -> stringResource(Res.string.fill_auto_no_city)
                    AutoFillProblem.TooLong ->
                        stringResource(Res.string.fill_auto_too_long, MAX_PLAN_DAYS, daysCount(state.length ?: 0))
                    AutoFillProblem.Offline -> stringResource(Res.string.fill_auto_offline)
                    null -> stringResource(Res.string.fill_auto_hint)
                },
                selected = state.fill == TripFill.Auto && problem == null,
                onClick = { model.chooseFill(TripFill.Auto) },
                enabled = problem == null,
                extra = if (problem == AutoFillProblem.Offline) {
                    { WizardRetryButton { model.retryAreas() } }
                } else {
                    null
                },
            )
            ChoiceCard(
                icon = HandIcon,
                title = stringResource(Res.string.fill_manual),
                text = stringResource(Res.string.fill_manual_hint),
                selected = state.fill == TripFill.Manual,
                onClick = { model.chooseFill(TripFill.Manual) },
            )
        }
    }
}

/** Шаг «Как передвигаемся?»: способ и темп — от них зависит, сколько мест поместится в день. */
@Composable
internal fun TravelStep(state: TripWizardState, model: TripWizardViewModel) {
    WizardPage(state, stringResource(Res.string.travel_title), model) { modifier ->
        WizardOptions(modifier) {
            for (profile in TravelProfile.entries) {
                ChoiceCard(
                    icon = when (profile) {
                        TravelProfile.Foot -> WalkIcon
                        TravelProfile.Car -> CarIcon
                    },
                    title = stringResource(profile.title),
                    text = stringResource(profile.hint),
                    selected = profile == state.profile,
                    onClick = { model.setProfile(profile) },
                )
            }
            Text(
                stringResource(Res.string.travel_pace),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            for (pace in Pace.entries) {
                ChoiceCard(
                    icon = pace.icon,
                    title = stringResource(pace.title),
                    text = stringResource(pace.hint),
                    selected = pace == state.pace,
                    onClick = { model.setPace(pace) },
                )
            }
        }
    }
}

private val TravelProfile.hint: StringResource
    get() = when (this) {
        TravelProfile.Foot -> Res.string.profile_foot_hint
        TravelProfile.Car -> Res.string.profile_car_hint
    }

private val Pace.icon: ImageVector
    get() = when (this) {
        Pace.Relaxed -> CupIcon
        Pace.Normal -> ClockIcon
        Pace.Intense -> BoltIcon
    }

private val Pace.hint: StringResource
    get() = when (this) {
        Pace.Relaxed -> Res.string.pace_relaxed_hint
        Pace.Normal -> Res.string.pace_normal_hint
        Pace.Intense -> Res.string.pace_intense_hint
    }
