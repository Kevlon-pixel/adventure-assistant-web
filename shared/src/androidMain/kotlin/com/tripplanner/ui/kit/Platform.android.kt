package com.tripplanner.ui.kit

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

internal actual val noFontPadding: PlatformTextStyle? = PlatformTextStyle(includeFontPadding = false)

@Composable
internal actual fun StatusBarStyle(lightIcons: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = view.context.activity()?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !lightIcons
    }
}

private fun Context.activity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

internal actual val fullScreenDialog: DialogProperties =
    DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

@Composable
internal actual fun RemoveSystemShade() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    SideEffect { window.setDimAmount(0f) }
}

@OptIn(ExperimentalMaterial3Api::class)
internal actual fun sheetProperties(lightSheet: Boolean): ModalBottomSheetProperties =
    ModalBottomSheetProperties(isAppearanceLightStatusBars = false, isAppearanceLightNavigationBars = lightSheet)

/** До Android 8 узнать это нельзя; там анимации останавливает сам Compose. */
@Composable
internal actual fun animationsDisabled(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()
