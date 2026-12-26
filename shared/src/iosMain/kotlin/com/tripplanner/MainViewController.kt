package com.tripplanner

import androidx.compose.ui.window.ComposeUIViewController
import com.tripplanner.ui.App
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController {
    useRussian()
    return ComposeUIViewController { App() }
}

/**
 * Приложение только на русском, а календарь и выбор времени берут язык и первый день недели
 * у устройства. Поэтому язык и регион заданы явно — только для этого приложения.
 */
private fun useRussian() {
    NSUserDefaults.standardUserDefaults.setObject(listOf("ru-RU"), forKey = "AppleLanguages")
    NSUserDefaults.standardUserDefaults.setObject("ru_RU", forKey = "AppleLocale")
}
