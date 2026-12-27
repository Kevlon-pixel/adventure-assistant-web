package com.tripplanner.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.tripplanner.res.Res
import com.tripplanner.res.photo
import com.tripplanner.res.photo_from_gallery
import com.tripplanner.res.photo_remove
import com.tripplanner.res.photo_take
import com.tripplanner.ui.kit.LocalRouteColors
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteShapes
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberCameraPickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import org.jetbrains.compose.resources.stringResource

/**
 * Две кнопки добавления фотографий: из галереи и с камеры.
 *
 * @param onPicked выбранные файлы; `fromCamera` — снимок сделан только что и лежит
 *   во временном файле, который после обработки можно удалить
 */
@Composable
fun PhotoButtons(enabled: Boolean, onPicked: (files: List<PlatformFile>, fromCamera: Boolean) -> Unit) {
    val gallery = rememberFilePickerLauncher(
        type = FileKitType.Image,
        mode = FileKitMode.Multiple(maxItems = 10),
    ) { files ->
        // null — пользователь закрыл выбор, ничего не выбрав.
        if (!files.isNullOrEmpty()) onPicked(files, false)
    }
    val camera = rememberCameraPickerLauncher { photo ->
        if (photo != null) onPicked(listOf(photo), true)
    }
    RouteIconButton(RouteIcons.Photo, stringResource(Res.string.photo_from_gallery), { gallery.launch() }, enabled = enabled)
    RouteIconButton(RouteIcons.Camera, stringResource(Res.string.photo_take), { camera.launch() }, enabled = enabled)
}

/**
 * Лента фотографий.
 *
 * @param onClick открыть снимок целиком
 * @param onRemove убрать снимок; если задано, на каждом снимке появляется крестик, а [size] должен
 *   быть не меньше [REMOVABLE_PHOTO_SIZE]
 * @param loading в конце ленты переливается заготовка — новые снимки ещё обрабатываются
 */
@Composable
fun PhotoStrip(
    photos: List<String>,
    size: Dp,
    modifier: Modifier = Modifier,
    onClick: ((String) -> Unit)? = null,
    onRemove: ((String) -> Unit)? = null,
    loading: Boolean = false,
) {
    val shape = RouteShapes.Control
    LazyRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(photos, key = { it }) { photo ->
            Box(Modifier.size(size)) {
                NetworkImage(
                    url = LocalImageUrls.current.full(photo),
                    contentDescription = stringResource(Res.string.photo),
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .then(if (onClick != null) Modifier.clickable { onClick(photo) } else Modifier),
                )
                if (onRemove != null) {
                    // Нажимается область больше самого крестика: в мелкую цель трудно попасть.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(REMOVE_TOUCH_SIZE)
                            .clickable(role = Role.Button) { onRemove(photo) }
                            .padding(4.dp),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        // Подложка под крестиком: он должен читаться на любом снимке.
                        Box(
                            modifier = Modifier.size(28.dp).background(LocalRouteColors.current.bg, RouteShapes.MenuItem),
                            contentAlignment = Alignment.Center,
                        ) {
                            RouteIcon(
                                RouteIcons.Close,
                                stringResource(Res.string.photo_remove),
                                size = 20.dp,
                                tint = LocalRouteColors.current.ink,
                            )
                        }
                    }
                }
            }
        }
        if (loading) {
            item(key = "loading") {
                Skeleton { Bone(Modifier.size(size), shape) }
            }
        }
    }
}

private val REMOVE_TOUCH_SIZE = 48.dp

/** Снимок с крестиком: область нажатия крестика занимает не больше четверти снимка. */
internal val REMOVABLE_PHOTO_SIZE = 96.dp

/** Снимок во весь экран; закрывается нажатием. */
@Composable
fun PhotoViewer(photo: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = LocalImageUrls.current.full(photo),
                contentDescription = stringResource(Res.string.photo),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
