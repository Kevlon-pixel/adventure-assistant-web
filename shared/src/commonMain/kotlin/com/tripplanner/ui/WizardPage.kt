package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.res.Res
import com.tripplanner.res.action_retry
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.PinnedBar
import com.tripplanner.ui.kit.RouteBanner
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.ScreenPadding
import org.jetbrains.compose.resources.stringResource

/** Больше этой доли экрана закреплённое внизу с подробностями не занимает. */
private const val DETAILS_SHARE = 0.45f

/**
 * Каркас шага: вопрос сверху, ответы, закреплённая внизу кнопка. На повёрнутом экране вопрос и
 * кнопка стоят сбоку, ответам остаётся вся высота.
 *
 * @param bottom что закреплено внизу; null — ничего, ответам достаётся и это место
 * @param details что стоит над [bottom] и прокручивается, если при крупном шрифте закрыло бы ответы
 */
@Composable
internal fun WizardPage(
    state: TripWizardState,
    title: String,
    model: TripWizardViewModel,
    bottom: (@Composable ColumnScope.() -> Unit)? = { WizardNextButton(state, model::next) },
    details: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable (Modifier) -> Unit,
) {
    // По окну, а не по остатку над клавиатурой: иначе на узком экране она сменила бы раскладку, и поле потеряло бы фокус.
    val turned = LocalWindowInfo.current.containerSize.let { it.width > it.height }
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            if (turned) {
                Row {
                    Column(Modifier.width(WIZARD_SIDE_WIDTH).fillMaxHeight()) {
                        WizardHeader(state, title, model::back)
                        // С крупным шрифтом содержимое полосы бывает выше экрана.
                        if (bottom != null) {
                            Box(Modifier.weight(1f), contentAlignment = Alignment.BottomStart) {
                                Column(Modifier.verticalScroll(rememberScrollState())) {
                                    PinnedBar {
                                        details?.invoke(this)
                                        bottom()
                                    }
                                }
                            }
                        }
                    }
                    content(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                // С открытой клавиатурой важнее поле, а не то, что над ним.
                val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                val barHeight = if (typing) maxHeight else maxHeight * DETAILS_SHARE
                Column {
                    WizardHeader(state, title, model::back)
                    content(Modifier.weight(1f).fillMaxWidth())
                    if (bottom != null) {
                        PinnedBar(if (details != null) Modifier.heightIn(max = barHeight) else Modifier) {
                            if (details != null) {
                                Column(
                                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    content = details,
                                )
                            }
                            bottom()
                        }
                    }
                }
            }
        }
    }
}

/** Ответы, которые целиком помещаются на экран или прокручиваются, если он мал. */
@Composable
internal fun WizardOptions(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState())
            .padding(start = ScreenPadding, end = ScreenPadding, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** Карта не загрузилась: сообщение и повтор. */
@Composable
internal fun MapFailure(text: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    RouteBanner(
        text,
        RouteIcons.Offline,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        action = stringResource(Res.string.action_retry) to onRetry,
    )
}

/** То, что уже выбрано: галочка и подпись на месте кнопки. */
@Composable
internal fun ChosenMark(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RouteIcon(RouteIcons.Check, null, size = 20.dp)
        Text(text, style = RouteText.t4Bold)
    }
}

/** Подпись источника данных: её требует лицензия. */
@Composable
internal fun SourceNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = RouteText.t6, color = LocalRouteColors.current.mut)
}
