package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Pace
import com.tripplanner.model.TravelProfile
import com.tripplanner.res.Res
import com.tripplanner.res.action_retry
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
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteOption
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.RouteTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Шаг «Как заполнить поездку?»: приложение подберёт места или пользователь добавит их сам. */
@Composable
internal fun FillStep(state: TripWizardState, model: TripWizardViewModel) {
    WizardPage(state, stringResource(Res.string.fill_title), model) { modifier ->
        WizardOptions(modifier.selectableGroup()) {
            val problem = state.autoFillProblem
            Column {
                RouteOption(
                    title = stringResource(Res.string.fill_auto),
                    selected = state.fill == TripFill.Auto && problem == null,
                    onClick = { model.chooseFill(TripFill.Auto) },
                    hint = when (problem) {
                        AutoFillProblem.NoCity -> stringResource(Res.string.fill_auto_no_city)
                        AutoFillProblem.TooLong ->
                            stringResource(Res.string.fill_auto_too_long, MAX_PLAN_DAYS, daysCount(state.length ?: 0))
                        AutoFillProblem.Offline -> stringResource(Res.string.fill_auto_offline)
                        null -> stringResource(Res.string.fill_auto_hint)
                    },
                    icon = RouteIcons.Spark,
                    enabled = problem == null,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (problem == AutoFillProblem.Offline) {
                    RouteTextButton(stringResource(Res.string.action_retry), { model.retryAreas() })
                }
            }
            RouteOption(
                title = stringResource(Res.string.fill_manual),
                selected = state.fill == TripFill.Manual,
                onClick = { model.chooseFill(TripFill.Manual) },
                hint = stringResource(Res.string.fill_manual_hint),
                icon = RouteIcons.Hand,
            )
        }
    }
}

/** Шаг «Как передвигаемся?»: способ и темп — от них зависит, сколько мест поместится в день. */
@Composable
internal fun TravelStep(state: TripWizardState, model: TripWizardViewModel) {
    WizardPage(state, stringResource(Res.string.travel_title), model) { modifier ->
        WizardOptions(modifier) {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (profile in TravelProfile.entries) {
                    RouteOption(
                        title = stringResource(profile.title),
                        selected = profile == state.profile,
                        onClick = { model.setProfile(profile) },
                        hint = stringResource(profile.hint),
                        icon = when (profile) {
                            TravelProfile.Foot -> RouteIcons.Walk
                            TravelProfile.Car -> RouteIcons.Car
                        },
                    )
                }
            }
            RouteTitle(
                stringResource(Res.string.travel_pace),
                Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
                RouteText.t3,
            )
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (pace in Pace.entries) {
                    RouteOption(
                        title = stringResource(pace.title),
                        selected = pace == state.pace,
                        onClick = { model.setPace(pace) },
                        hint = stringResource(pace.hint),
                        icon = pace.icon,
                    )
                }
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
        Pace.Relaxed -> RouteIcons.PaceRelaxed
        Pace.Normal -> RouteIcons.PaceNormal
        Pace.Intense -> RouteIcons.PaceIntense
    }

private val Pace.hint: StringResource
    get() = when (this) {
        Pace.Relaxed -> Res.string.pace_relaxed_hint
        Pace.Normal -> Res.string.pace_normal_hint
        Pace.Intense -> Res.string.pace_intense_hint
    }
