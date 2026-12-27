package com.tripplanner.ui.kit

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.window.DialogProperties
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIApplication
import platform.UIKit.UIStatusBarStyleDarkContent
import platform.UIKit.UIStatusBarStyleLightContent
import platform.UIKit.setStatusBarStyle

internal actual val noFontPadding: PlatformTextStyle? = null

// Работает, потому что в Info.plist выключен UIViewControllerBasedStatusBarAppearance.
@Composable
internal actual fun StatusBarStyle(lightIcons: Boolean) {
    SideEffect {
        UIApplication.sharedApplication.setStatusBarStyle(
            if (lightIcons) UIStatusBarStyleLightContent else UIStatusBarStyleDarkContent,
            animated = false,
        )
    }
}

internal actual val fullScreenDialog: DialogProperties =
    DialogProperties(usePlatformDefaultWidth = false, usePlatformInsets = false, scrimColor = Color.Transparent)

@Composable
internal actual fun RemoveSystemShade() = Unit

@OptIn(ExperimentalMaterial3Api::class)
internal actual fun sheetProperties(lightSheet: Boolean) = ModalBottomSheetProperties()

@Composable
internal actual fun animationsDisabled(): Boolean = UIAccessibilityIsReduceMotionEnabled()
