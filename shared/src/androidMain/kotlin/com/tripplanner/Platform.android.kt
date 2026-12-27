package com.tripplanner.data

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.tripplanner.db.AppDatabase

/** Контекст приложения. Задаётся один раз при старте, до первого обращения к данным. */
object AndroidContext {
    lateinit var app: Context
}

// 10.0.2.2 — адрес компьютера, на котором запущен эмулятор Android.
// На реальном телефоне адрес сервера задаётся на экране входа. Релизная сборка без своего адреса не собирается.
actual val defaultServerUrl: String = BUILD_SERVER_URL.ifEmpty { "http://10.0.2.2:8000" }

actual val pushPlatformName: String = "android"

actual fun createSqlDriver(): SqlDriver = AndroidSqliteDriver(AppDatabase.Schema, AndroidContext.app, DATABASE_NAME)
