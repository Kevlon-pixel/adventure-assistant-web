package com.tripplanner.data

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Вид карты. Слой данных знает только код вида: по нему вид хранится в настройках
 * и в описании сохранённого участка. Адрес стиля — дело движка карты, см. пакет `map`.
 */
enum class MapStyle(val code: String) {
    Standard("liberty"),
    Bright("bright"),
    Light("positron"),
    Dark("dark"),
}

/**
 * Настройки карты на этом устройстве. К учётной записи не привязаны: выход из неё
 * их не сбрасывает.
 */
class MapPreferences(private val settings: Settings = Settings()) {
    private val _style = MutableStateFlow(
        settings.getStringOrNull(KEY_STYLE)?.let { code -> MapStyle.entries.firstOrNull { it.code == code } }
            ?: MapStyle.Standard,
    )

    /** Вид, в котором показываются карты, не сохранённые для работы без сети. */
    val style: StateFlow<MapStyle> = _style.asStateFlow()

    fun setStyle(style: MapStyle) {
        settings.putString(KEY_STYLE, style.code)
        _style.value = style
    }

    private companion object {
        const val KEY_STYLE = "map_style"
    }
}
