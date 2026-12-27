package com.tripplanner

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.tripplanner.ui.App
import java.util.Locale

class MainActivity : ComponentActivity() {
    /**
     * Приложение только на русском, а календарь и выбор времени берут язык и первый день недели
     * у устройства. Поэтому язык экрана задан явно.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        Locale.setDefault(RUSSIAN)
        applyOverrideConfiguration(
            Configuration().apply {
                setLocale(RUSSIAN)
                // Ноль — «не менять»: иначе размер шрифта из настроек устройства сбросился бы.
                fontScale = 0f
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Полосу под кнопками навигации красит само приложение: системная подложка в тёмной теме другого цвета.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContent {
            App()
        }
    }

    private companion object {
        val RUSSIAN = Locale.forLanguageTag("ru-RU")
    }
}
