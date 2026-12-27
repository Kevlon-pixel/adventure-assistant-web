package com.tripplanner.data

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import com.tripplanner.db.AppDatabase

// Симулятор iOS делит сеть с компьютером, поэтому сервер доступен по localhost.
actual val defaultServerUrl: String = BUILD_SERVER_URL.ifEmpty { "http://localhost:8000" }

actual val pushPlatformName: String = "ios"

actual fun createSqlDriver(): SqlDriver = NativeSqliteDriver(AppDatabase.Schema, DATABASE_NAME)
