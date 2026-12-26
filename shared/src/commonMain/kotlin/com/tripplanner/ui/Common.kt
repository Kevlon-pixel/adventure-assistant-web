package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.SessionStore
import com.tripplanner.data.isLocalPhoto
import com.tripplanner.data.symbolCount
import com.tripplanner.model.Pace
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.UserRole
import com.tripplanner.res.Res
import com.tripplanner.res.action_back
import com.tripplanner.res.input_limit
import com.tripplanner.res.pace_intense
import com.tripplanner.res.pace_normal
import com.tripplanner.res.pace_relaxed
import com.tripplanner.res.profile_car
import com.tripplanner.res.profile_foot
import com.tripplanner.res.role_admin
import com.tripplanner.res.role_moderator
import com.tripplanner.res.role_user
import com.tripplanner.res.unsent_discard
import com.tripplanner.res.unsent_stay
import com.tripplanner.res.unsent_text
import com.tripplanner.res.unsent_title
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Адреса картинок. Ссылки на загруженные фотографии сервер отдаёт относительными
 * (/media/...), а на внешние (Викисклад) — полными; относительные дополняются адресом
 * сервера. Снимок, ещё не загруженный на сервер, показывается из файла на устройстве.
 */
class ImageUrls(private val session: SessionStore, private val photos: PhotoStore) {
    fun full(url: String): String = when {
        isLocalPhoto(url) -> photos.displayUrl(url)
        url.startsWith("/") -> session.serverUrl + url
        else -> url
    }

    /**
     * Адрес уменьшенной картинки для списков. Викисклад отдаёт изображение нужной ширины
     * по параметру width — незачем качать большую фотографию ради миниатюры.
     */
    fun thumbnail(url: String): String = full(url).replace(WIKIMEDIA_FULL_WIDTH, WIKIMEDIA_THUMB_WIDTH)

    private companion object {
        const val WIKIMEDIA_FULL_WIDTH = "?width=1000"
        const val WIKIMEDIA_THUMB_WIDTH = "?width=300"
    }
}

/** Задаётся один раз в корне приложения: экранам незачем знать, откуда берутся адреса. */
val LocalImageUrls = staticCompositionLocalOf<ImageUrls> { error("ImageUrls is not provided") }

// Подписи перечислений из модели: сами перечисления о текстах интерфейса не знают.

val TravelProfile.title: StringResource
    get() = when (this) {
        TravelProfile.Foot -> Res.string.profile_foot
        TravelProfile.Car -> Res.string.profile_car
    }

val Pace.title: StringResource
    get() = when (this) {
        Pace.Relaxed -> Res.string.pace_relaxed
        Pace.Normal -> Res.string.pace_normal
        Pace.Intense -> Res.string.pace_intense
    }

val UserRole.title: StringResource
    get() = when (this) {
        UserRole.User -> Res.string.role_user
        UserRole.Moderator -> Res.string.role_moderator
        UserRole.Admin -> Res.string.role_admin
    }

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.action_back))
    }
}

/** Показывает сообщение во всплывающей плашке и сообщает, что оно показано. */
@Composable
fun MessageEffect(message: UiText?, snackbar: SnackbarHostState, onShown: () -> Unit) {
    val text = message?.resolve()
    LaunchedEffect(message) {
        if (text != null) {
            snackbar.showSnackbar(text)
            onShown()
        }
    }
}

/**
 * Подсказка о пределе под полем ввода. Появляется, когда текст дошёл до предела: иначе
 * непонятно, почему буквы больше не вводятся.
 */
internal fun limitHint(text: String, max: Int): (@Composable () -> Unit)? =
    if (text.symbolCount() < max) null else ({ Text(stringResource(Res.string.input_limit, max)) })

/**
 * Перед выходом или сменой аккаунта остались неотправленные правки: без согласия пользователя
 * они не стираются. Тексты по умолчанию — о выходе.
 */
@Composable
internal fun UnsentEditsDialog(
    onStay: () -> Unit,
    onDiscard: () -> Unit,
    text: String = stringResource(Res.string.unsent_text),
    stay: String = stringResource(Res.string.unsent_stay),
    discard: String = stringResource(Res.string.unsent_discard),
) {
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text(stringResource(Res.string.unsent_title)) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text(discard, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onStay) { Text(stay) } },
    )
}

/** С такого размера шрифта то, что обычно стоит в одну строку, в неё уже не помещается. */
internal const val LARGE_FONT_SCALE = 1.3f

/** Мельче половины размера слово не уменьшается: длинная ссылка стала бы нечитаемой, лучше её перенести. */
private const val MIN_WORD_SCALE = 0.5f

/**
 * Не даёт крупному шрифту разорвать слово: если самое длинное слово шире отведённого места,
 * текст уменьшается целиком. Пока слова помещаются, ничего не меняется.
 *
 * @param texts сам текст, а в ряду подписей — весь ряд, чтобы размер у них был один
 * @param style стиль, которым этот текст написан
 */
@Composable
internal fun Modifier.keepWordsWhole(texts: List<String>, style: TextStyle = LocalTextStyle.current): Modifier {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val longestWord = remember(texts, style, density) {
        texts.flatMap { it.split(' ') }.maxOf { measurer.measure(it, style, softWrap = false).size.width }
    }
    return layout { measurable, constraints ->
        val scale = if (longestWord > constraints.maxWidth) constraints.maxWidth.toFloat() / longestWord else 1f
        if (scale == 1f || scale < MIN_WORD_SCALE) {
            val text = measurable.measure(constraints)
            layout(text.width, text.height) { text.place(0, 0) }
        } else {
            val text = measurable.measure(Constraints(maxWidth = longestWord))
            layout(
                constraints.constrainWidth((text.width * scale).roundToInt()),
                constraints.constrainHeight((text.height * scale).roundToInt()),
            ) {
                text.placeWithLayer(0, 0) {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
            }
        }
    }
}

/** Раздел экрана: заголовок, необязательное пояснение и содержимое. */
@Composable
internal fun Section(title: String, hint: String? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        hint?.let { Hint(it) }
        content()
    }
}

/** Цвета строки списка внутри окна: без собственного фона, иначе строка выглядит серой заплаткой. */
@Composable
internal fun dialogListItemColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

/** Пояснение приглушённым цветом. */
@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Отступы для экранов-вкладок: системную панель навигации снизу уже учёл каркас главного экрана,
 * а верхнюю панель состояния учитывает сама шапка вкладки.
 */
val TabInsets = WindowInsets(0, 0, 0, 0)
