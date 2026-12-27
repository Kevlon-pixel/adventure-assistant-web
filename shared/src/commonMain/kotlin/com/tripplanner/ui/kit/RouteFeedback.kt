package com.tripplanner.ui.kit

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val SPIN_MS = 900

/** Кольцо ожидания: в кнопке и там, где скелетон не к месту. */
@Composable
fun RouteSpinner(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = LocalContentColor.current) {
    val turn by rememberInfiniteTransition()
        .animateFloat(0f, 360f, infiniteRepeatable(tween(SPIN_MS, easing = LinearEasing)))
    Box(
        modifier.progressSemantics().size(size).drawBehind {
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2
            val arc = Size(this.size.width - stroke.width, this.size.height - stroke.width)
            drawArc(color.copy(alpha = 0.3f), 0f, 360f, false, Offset(inset, inset), arc, style = stroke)
            drawArc(color, turn - 90f, 90f, false, Offset(inset, inset), arc, style = stroke)
        },
    )
}

/** Всплывающие сообщения экрана. Заменяет `SnackbarHost`. */
@Composable
fun RouteSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val colors = LocalRouteColors.current
    SnackbarHost(state, modifier) { data ->
        // Свой вместо `Snackbar`: у того тень, которую нельзя убрать.
        val action = data.visuals.actionLabel
        val button: @Composable () -> Unit = {
            if (action != null) RouteTextButton(action, data::performAction, Modifier.padding(horizontal = 4.dp))
        }
        CompositionLocalProvider(LocalContentColor provides colors.bg) {
            Column(
                Modifier.padding(horizontal = ScreenPadding, vertical = 12.dp).widthIn(max = 600.dp).fillMaxWidth()
                    .background(colors.ink, RouteShapes.Control).padding(horizontal = 12.dp),
            ) {
                Row(Modifier.defaultMinSize(minHeight = MIN_TOUCH), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        data.visuals.message.withHardSpaces(),
                        Modifier.weight(1f).padding(vertical = 12.dp),
                        style = RouteText.t5,
                    )
                    if (!isHugeText) button()
                }
                if (isHugeText) Box(Modifier.align(Alignment.End)) { button() }
            }
        }
    }
}

/** Обновление жестом вниз. Заменяет `PullToRefreshBox`: у того белый круг с тенью. */
@Composable
fun RouteRefreshBox(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRouteColors.current
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        indicator = {
            PullToRefreshDefaults.IndicatorBox(
                state = state,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                shape = RouteShapes.Control,
                containerColor = colors.act,
                elevation = 0.dp,
            ) {
                // Пока тянут — стрелка, отпустили — кольцо: видно, что обновление началось.
                if (refreshing) {
                    RouteSpinner(color = colors.onAct)
                } else {
                    RouteIcon(RouteIcons.Refresh, null, Modifier.padding(4.dp), size = 20.dp, tint = colors.onAct)
                }
            }
        },
        content = content,
    )
}
