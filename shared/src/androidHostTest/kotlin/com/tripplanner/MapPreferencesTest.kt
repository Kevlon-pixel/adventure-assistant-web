package com.tripplanner

import com.russhwolf.settings.MapSettings
import com.tripplanner.data.MapPreferences
import com.tripplanner.data.MapStyle
import kotlin.test.Test
import kotlin.test.assertEquals

class MapPreferencesTest {
    @Test
    fun chosenStyleSurvivesRestart() {
        val settings = MapSettings()
        assertEquals(MapStyle.Standard, MapPreferences(settings).style.value)

        MapPreferences(settings).setStyle(MapStyle.Dark)
        assertEquals(MapStyle.Dark, MapPreferences(settings).style.value)

        // Вид, которого в этой версии приложения уже нет, заменяется стандартным.
        settings.putString("map_style", "retired")
        assertEquals(MapStyle.Standard, MapPreferences(settings).style.value)
    }
}
