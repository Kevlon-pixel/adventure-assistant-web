package com.tripplanner.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.tripplanner.res.Res
import com.tripplanner.res.action_retry
import com.tripplanner.res.loading
import com.tripplanner.res.problem_check_connection
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import com.tripplanner.ui.kit.IconTile
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.animationsDisabled
import com.tripplanner.ui.kit.withHardSpaces
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.delay

/**
 * Скелетоны — заготовки на месте содержимого, которого пока нет. Они медленно мерцают, а если в системе
 * анимации отключены — стоят неподвижно.
 *
 * Экран показывает скелетон всегда, когда показывать нечего: данные ещё загружаются,
 * загрузка не удалась или данных нет вовсе. Если за [SKELETON_TIMEOUT_MS] содержимое
 * так и не появилось, скелетон сменяется объяснением, что произошло ([SkeletonOrProblem]).
 */

/** Сколько ждать содержимого, прежде чем объяснить пользователю, почему его нет. */
const val SKELETON_TIMEOUT_MS = 5_000L

/** Яркость заготовок; null — блок нарисован вне [Skeleton] и не мерцает. */
private val LocalBonePulse = compositionLocalOf<State<Float>?> { null }

/** На цветном указателе заготовки темнее его фона, а не цвета самого фона. */
private val LocalOnSignSkeleton = compositionLocalOf { false }

private const val PULSE_MS = 900
private const val PULSE_LOW = 0.55f

/** Область скелетона: все [Bone] внутри мерцают вместе. */
@Composable
fun Skeleton(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val pulse = if (animationsDisabled()) {
        null
    } else {
        rememberInfiniteTransition().animateFloat(
            initialValue = PULSE_LOW,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(PULSE_MS), RepeatMode.Reverse),
        )
    }
    CompositionLocalProvider(LocalBonePulse provides pulse) {
        // Заготовки не несут смысла для экранного диктора: вместо десятка серых блоков
        // он произносит одно слово.
        val label = stringResource(Res.string.loading)
        Box(modifier.clearAndSetSemantics { contentDescription = label }) {
            content()
        }
    }
}

/**
 * Что сказать пользователю, если содержимое так и не появилось.
 *
 * @param action подпись кнопки и действие — например, повторить загрузку
 * @param icon значок над заголовком
 */
data class Problem(
    val title: String,
    val details: String? = null,
    val action: Pair<String, () -> Unit>? = null,
    val icon: ImageVector? = null,
)

/**
 * Скелетон, который через [SKELETON_TIMEOUT_MS] сменяется объяснением проблемы.
 *
 * [problem] читается в момент показа, поэтому описывает положение дел на тот момент:
 * загрузка всё ещё идёт, завершилась ошибкой или данных просто нет.
 * Смена [resetKey] (новая попытка, новый запрос) начинает ожидание заново.
 */
@Composable
fun SkeletonOrProblem(
    problem: Problem,
    modifier: Modifier = Modifier,
    resetKey: Any? = Unit,
    skeleton: @Composable () -> Unit,
) {
    var timedOut by remember(resetKey) { mutableStateOf(false) }
    LaunchedEffect(resetKey) {
        delay(SKELETON_TIMEOUT_MS)
        timedOut = true
    }
    if (timedOut) {
        ProblemView(problem, modifier)
    } else {
        Skeleton(modifier) { skeleton() }
    }
}

@Composable
fun ProblemView(problem: Problem, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        problem.icon?.let { IconTile(it) }
        RouteTitle(problem.title, style = RouteText.t2, fit = true)
        problem.details?.let { Text(it.withHardSpaces(), style = RouteText.t4) }
        problem.action?.let { (label, onClick) -> RouteButton(label, onClick) }
    }
}

/**
 * Почему содержимого нет: загрузка не удалась либо идёт дольше, чем ждёт скелетон.
 *
 * @param slow заголовок для затянувшейся загрузки
 * @param failed заголовок для сбоя; подробности берутся из самой ошибки
 */
@Composable
fun Load<*>.problem(slow: StringResource, failed: StringResource, onRetry: () -> Unit): Problem =
    loadProblem(error, slow, failed, onRetry)

@Composable
fun loadProblem(error: UiText?, slow: StringResource, failed: StringResource, onRetry: () -> Unit): Problem {
    val retry = stringResource(Res.string.action_retry) to onRetry
    return if (error != null) {
        Problem(stringResource(failed), error.resolve(), retry, RouteIcons.Offline)
    } else {
        Problem(stringResource(slow), stringResource(Res.string.problem_check_connection), retry, RouteIcons.Offline)
    }
}

/** Одна заготовка скелетона. Размер задаётся модификатором. */
@Composable
fun Bone(modifier: Modifier = Modifier, shape: Shape = RouteShapes.Mark) {
    val pulse = LocalBonePulse.current
    val colors = LocalRouteColors.current
    val color = if (LocalOnSignSkeleton.current) colors.line else colors.soft
    // Яркость читается на этапе отрисовки, поэтому мерцание не вызывает перекомпоновку.
    Box(modifier.clip(shape).drawBehind { drawRect(color, alpha = pulse?.value ?: 1f) })
}

/** Заготовка указателя поездки: плашка с заготовками строк. */
@Composable
private fun BoneSign(content: @Composable ColumnScope.() -> Unit) {
    CompositionLocalProvider(LocalOnSignSkeleton provides true) {
        Column(
            Modifier.fillMaxWidth().background(LocalRouteColors.current.soft, RouteShapes.Card).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** Строка текста: [fraction] — доля ширины родителя. */
@Composable
fun BoneLine(fraction: Float, height: Dp = 14.dp) {
    Bone(Modifier.fillMaxWidth(fraction).height(height))
}

// --- Заготовки конкретных элементов. Повторяют размеры настоящих, чтобы экран не «прыгал». ---

@Composable
fun TripCardSkeleton() {
    BoneSign {
        BoneLine(0.62f, 28.dp)
        BoneLine(0.36f, 18.dp)
        BoneLine(0.28f, 18.dp)
        BoneLine(0.9f, 36.dp)
    }
}

@Composable
fun PlaceRowSkeleton() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Bone(Modifier.size(64.dp), RouteShapes.Control)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BoneLine(0.7f, 18.dp)
            BoneLine(0.45f)
        }
    }
}

@Composable
fun PlannedItemSkeleton() {
    ContentCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Bone(Modifier.size(56.dp), RouteShapes.Control)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BoneLine(0.6f, 18.dp)
                BoneLine(0.3f)
            }
        }
    }
}

@Composable
fun NoteSkeleton() {
    ContentCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BoneLine(0.9f)
            BoneLine(0.55f)
        }
    }
}

/** Ряд «чипов» разной ширины — категории и интересы. */
@Composable
fun ChipsSkeleton(modifier: Modifier = Modifier, count: Int = 6) {
    val widths = listOf(132.dp, 76.dp, 118.dp, 104.dp, 68.dp, 92.dp, 84.dp, 124.dp)
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(count) { index ->
            Bone(Modifier.width(widths[index % widths.size]).height(36.dp), RouteShapes.Control)
        }
    }
}

/** Карточка дня в подобранном маршруте. */
@Composable
fun PlanDaySkeleton() {
    ContentCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BoneLine(0.5f, 20.dp)
            BoneLine(0.65f)
            repeat(4) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    Bone(Modifier.width(48.dp).height(16.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BoneLine(0.75f, 16.dp)
                        BoneLine(0.2f, 12.dp)
                    }
                }
            }
        }
    }
}

/** Карточка места: фотография, заголовок, кнопка, описание, справочные строки. */
@Composable
fun PlaceDetailsSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Bone(Modifier.fillMaxWidth().height(344.dp), RectangleShape)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BoneLine(0.7f, 26.dp)
            BoneLine(0.4f)
            Bone(Modifier.fillMaxWidth().height(44.dp), RouteShapes.Control)
            repeat(4) { BoneLine(1f) }
            BoneLine(0.6f)
            repeat(2) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BoneLine(0.25f, 12.dp)
                    BoneLine(0.5f, 16.dp)
                }
            }
        }
    }
}

/** Форма: поля ввода и кнопка. */
@Composable
fun FormSkeleton(fields: Int = 3) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(fields) { Bone(Modifier.fillMaxWidth().height(58.dp), RouteShapes.Control) }
        Bone(Modifier.fillMaxWidth().height(44.dp), RouteShapes.Control)
    }
}

/**
 * Картинка из сети. Пока она загружается, на её месте мерцает заготовка;
 * если загрузить не удалось — [fallback], по умолчанию место остаётся пустым.
 */
@Composable
fun NetworkImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    fallback: @Composable () -> Unit = {},
) {
    var loading by remember(url) { mutableStateOf(true) }
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier) {
        if (loading) {
            Skeleton(Modifier.matchParentSize()) {
                Bone(Modifier.fillMaxSize(), RectangleShape)
            }
        }
        AsyncImage(
            model = url,
            contentDescription = contentDescription,
            contentScale = contentScale,
            onSuccess = { loading = false },
            onError = {
                loading = false
                failed = true
            },
            modifier = Modifier.matchParentSize(),
        )
        if (failed) fallback()
    }
}
