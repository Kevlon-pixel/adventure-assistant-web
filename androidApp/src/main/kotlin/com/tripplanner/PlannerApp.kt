package com.tripplanner

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import com.tripplanner.data.AndroidContext
import com.tripplanner.AppGraph

class PlannerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Локальной базе нужен контекст приложения — отдаём его до создания любых экранов.
        AndroidContext.app = this
        createReminderChannel(this)
        // Общий код не знает о Firebase: источник токена устройства ему даёт приложение.
        AppGraph.instance.push.tokenSource = FirebaseTokenSource()
        // Появилась сеть — уходит накопленное без неё: правки, выключение напоминаний, сброс токена.
        // Слежение живёт вместе с процессом.
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = AppGraph.instance.syncPending()
            },
        )
    }
}
