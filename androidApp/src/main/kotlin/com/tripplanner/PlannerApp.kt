package com.tripplanner

import android.app.Application
import com.tripplanner.data.AndroidContext
import com.tripplanner.data.AppGraph

class PlannerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Локальной базе нужен контекст приложения — отдаём его до создания любых экранов.
        AndroidContext.app = this
        createReminderChannel(this)
        // Общий код не знает о Firebase: источник токена устройства ему даёт приложение.
        AppGraph.instance.push.tokenSource = FirebaseTokenSource()
    }
}
