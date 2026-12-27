package com.tripplanner.ui.kit

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.window.DialogProperties

// То, что на Android и iOS делается по-разному.

/** Цвет значков системной строки: светлые на тёмной шапке и наоборот. */
@Composable
internal expect fun StatusBarStyle(lightIcons: Boolean)

/** Окно во весь экран: место, поля и затемнение рисует само приложение. */
internal expect val fullScreenDialog: DialogProperties

/** Убирает системное затемнение под окном: у приложения своё. */
@Composable
internal expect fun RemoveSystemShade()

/**
 * Свойства шторки: значки системной строки над затемнением светлые, а кнопки навигации — под цвет самой
 * шторки. На Android у неё своё окно, и [StatusBarIcons] на него не действует.
 */
@OptIn(ExperimentalMaterial3Api::class)
internal expect fun sheetProperties(lightSheet: Boolean): ModalBottomSheetProperties

/** В настройках устройства анимации выключены. */
@Composable
internal expect fun animationsDisabled(): Boolean

private class StatusBarRequest(val lightIcons: Boolean)

/** Просьбы шапок, которые сейчас на экране; действует последняя. */
private val LocalStatusBar = staticCompositionLocalOf<SnapshotStateList<StatusBarRequest>?> { null }

/** Корень темы: красит значки системной строки так, как просит шапка экрана, а без неё — по теме. */
@Composable
internal fun SystemBars(dark: Boolean, content: @Composable () -> Unit) {
    val requests = remember { mutableStateListOf<StatusBarRequest>() }
    StatusBarStyle(lightIcons = requests.lastOrNull()?.lightIcons ?: dark)
    CompositionLocalProvider(LocalStatusBar provides requests, content = content)
}

/**
 * Пока это на экране, значки системной строки светлые либо тёмные. Нужно экрану, у которого под строкой
 * не фон темы; [RouteHeader] вызывает это сам.
 */
@Composable
fun StatusBarIcons(light: Boolean) {
    val requests = LocalStatusBar.current ?: return
    // При смене экрана новая шапка появляется раньше, чем убирается прежняя, поэтому просьбы хранятся списком.
    DisposableEffect(light, requests) {
        val request = StatusBarRequest(light)
        requests += request
        onDispose { requests -= request }
    }
}
