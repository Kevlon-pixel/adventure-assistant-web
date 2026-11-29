package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.data.PhotoStore
import com.tripplanner.data.SessionStore
import com.tripplanner.data.isLocalPhoto
import com.tripplanner.model.Pace
import com.tripplanner.model.TravelProfile
import com.tripplanner.model.UserRole
import com.tripplanner.res.Res
import com.tripplanner.res.action_back
import com.tripplanner.res.pace_intense
import com.tripplanner.res.pace_normal
import com.tripplanner.res.pace_relaxed
import com.tripplanner.res.profile_car
import com.tripplanner.res.profile_foot
import com.tripplanner.res.role_admin
import com.tripplanner.res.role_moderator
import com.tripplanner.res.role_user
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.resolve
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

/** Подпись для экранного диктора у элемента, чей видимый текст — один знак. */
fun Modifier.semanticsLabel(label: String): Modifier = semantics { contentDescription = label }
