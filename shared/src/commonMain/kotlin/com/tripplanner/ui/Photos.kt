package com.tripplanner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberCameraPickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher

// В базовом наборе значков Material нет значков фотографии, камеры и загрузки, а подключать
// ради трёх значков расширенный набор на тысячи картинок незачем — они заданы контурами здесь.
// Контуры — из открытого набора Material Icons.

private fun vectorIcon(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        for (path in paths) {
            addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black))
        }
    }.build()

val PhotoIcon: ImageVector by lazy {
    vectorIcon(
        "Photo",
        "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2z" +
            "M8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z",
    )
}

val CameraIcon: ImageVector by lazy {
    vectorIcon(
        "Camera",
        "M12,12m-3.2,0a3.2,3.2 0,1 1,6.4 0a3.2,3.2 0,1 1,-6.4 0",
        "M9,2L7.17,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2h-3.17L15,2H9z" +
            "M12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z",
    )
}

val DownloadIcon: ImageVector by lazy {
    vectorIcon("Download", "M5,20h14v-2H5V20zM19,9h-4V3H9v6H5l7,7L19,9z")
}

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
    IconButton(onClick = { gallery.launch() }, enabled = enabled) {
        Icon(PhotoIcon, contentDescription = "Добавить фото из галереи")
    }
    IconButton(onClick = { camera.launch() }, enabled = enabled) {
        Icon(CameraIcon, contentDescription = "Сделать снимок")
    }
}

/**
 * Лента фотографий.
 *
 * @param onClick открыть снимок целиком
 * @param onRemove убрать снимок; если задано, на каждом снимке появляется крестик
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
    val shape = RoundedCornerShape(8.dp)
    LazyRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(photos, key = { it }) { photo ->
            Box(Modifier.size(size)) {
                NetworkImage(
                    url = resolveImageUrl(photo),
                    contentDescription = "Фотография",
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .then(if (onClick != null) Modifier.clickable { onClick(photo) } else Modifier),
                )
                if (onRemove != null) {
                    // Тёмная подложка под крестиком: он должен читаться на любом снимке.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(24.dp)
                            .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                            .clickable { onRemove(photo) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Убрать фото",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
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

/** Снимок во весь экран; закрывается нажатием. */
@Composable
fun PhotoViewer(photo: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = resolveImageUrl(photo),
                contentDescription = "Фотография",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
