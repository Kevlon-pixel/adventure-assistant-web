package com.tripplanner.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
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
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.delay

/**
 * Скелетоны — переливающиеся серые заготовки на месте содержимого, которого пока нет.
 *
 * Экран показывает скелетон всегда, когда показывать нечего: данные ещё загружаются,
 * загрузка не удалась или данных нет вовсе. Если за [SKELETON_TIMEOUT_MS] содержимое
 * так и не появилось, скелетон сменяется объяснением, что произошло ([SkeletonOrProblem]).
 */

/** Сколько ждать содержимого, прежде чем объяснить пользователю, почему его нет. */
const val SKELETON_TIMEOUT_MS = 5_000L

/** Фаза перелива от 0 до 1; null — блок нарисован вне [Skeleton] и стоит неподвижно. */
private val LocalShimmerPhase = compositionLocalOf<State<Float>?> { null }

private const val SHIMMER_PERIOD_MS = 1200

/** Область скелетона: все [Bone] внутри переливаются синхронно. */
@Composable
fun Skeleton(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val phase = rememberInfiniteTransition().animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SHIMMER_PERIOD_MS, easing = LinearEasing)),
    )
    CompositionLocalProvider(LocalShimmerPhase provides phase) {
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
 */
data class Problem(
    val title: String,
    val details: String? = null,
    val action: Pair<String, () -> Unit>? = null,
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
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(problem.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        problem.details?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        problem.action?.let { (label, onClick) ->
            OutlinedButton(onClick = onClick, modifier = Modifier.padding(top = 8.dp)) { Text(label) }
        }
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
        Problem(stringResource(failed), error.resolve(), retry)
    } else {
        Problem(stringResource(slow), stringResource(Res.string.problem_check_connection), retry)
    }
}

/** Один серый блок скелетона. Размер задаётся модификатором. */
@Composable
fun Bone(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(6.dp)) {
    val phase = LocalShimmerPhase.current
    val onSurface = MaterialTheme.colorScheme.onSurface
    // Цвета — прозрачные оттенки цвета текста: одинаково читаются на фоне экрана,
    // на карточках и в тёмной теме.
    val base = onSurface.copy(alpha = 0.11f)
    val glow = onSurface.copy(alpha = 0.04f)
    Box(
        modifier.clip(shape).drawBehind {
            if (phase == null) {
                drawRect(base)
            } else {
                // Светлая полоса проезжает блок слева направо. Фаза читается на этапе
                // отрисовки, поэтому анимация не вызывает перекомпоновку.
                val band = size.width.coerceAtLeast(1f)
                val x = (phase.value * 3f - 1f) * band
                drawRect(
                    Brush.linearGradient(
                        colors = listOf(base, glow, base),
                        start = Offset(x - band, 0f),
                        end = Offset(x, 0f),
                    ),
                )
            }
        },
    )
}

/** Строка текста: [fraction] — доля ширины родителя. */
@Composable
fun BoneLine(fraction: Float, height: Dp = 14.dp) {
    Bone(Modifier.fillMaxWidth(fraction).height(height))
}

// --- Заготовки конкретных элементов. Повторяют размеры настоящих, чтобы экран не «прыгал». ---

@Composable
fun TripCardSkeleton() {
    ContentCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BoneLine(0.6f, 20.dp)
            BoneLine(0.4f)
            BoneLine(0.22f)
        }
    }
}

@Composable
fun PlaceRowSkeleton() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Bone(Modifier.size(64.dp), RoundedCornerShape(8.dp))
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
            Bone(Modifier.size(56.dp), RoundedCornerShape(12.dp))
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
            Bone(Modifier.width(widths[index % widths.size]).height(32.dp), RoundedCornerShape(8.dp))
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
        Bone(Modifier.fillMaxWidth().height(240.dp), RoundedCornerShape(0.dp))
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BoneLine(0.7f, 26.dp)
            BoneLine(0.4f)
            Bone(Modifier.fillMaxWidth().height(40.dp), RoundedCornerShape(20.dp))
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
        repeat(fields) { Bone(Modifier.fillMaxWidth().height(56.dp), RoundedCornerShape(4.dp)) }
        Bone(Modifier.fillMaxWidth().height(40.dp), RoundedCornerShape(20.dp))
    }
}

/** Раздел формы подбора маршрута: заголовок и набор вариантов. */
@Composable
fun SectionSkeleton(chips: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BoneLine(0.4f, 20.dp)
        ChipsSkeleton(count = chips)
    }
}

/**
 * Картинка из сети. Пока она загружается, на её месте переливается заготовка;
 * если загрузить не удалось, место остаётся пустым.
 */
@Composable
fun NetworkImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    var loading by remember(url) { mutableStateOf(true) }
    Box(modifier) {
        if (loading) {
            Skeleton(Modifier.matchParentSize()) {
                Bone(Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
            }
        }
        AsyncImage(
            model = url,
            contentDescription = contentDescription,
            contentScale = contentScale,
            onSuccess = { loading = false },
            onError = { loading = false },
            modifier = Modifier.matchParentSize(),
        )
    }
}
