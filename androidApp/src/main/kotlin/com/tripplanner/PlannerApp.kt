package com.tripplanner

import android.app.Application
import com.tripplanner.data.AndroidContext

class PlannerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Локальной базе нужен контекст приложения — отдаём его до создания любых экранов.
        AndroidContext.app = this
    }
}
