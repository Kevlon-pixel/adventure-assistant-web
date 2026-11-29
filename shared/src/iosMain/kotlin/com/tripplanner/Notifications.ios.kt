package com.tripplanner.ui

import androidx.compose.runtime.Composable

// Push-уведомления на iOS не подключены, поэтому и разрешение не запрашивается.
@Composable
actual fun rememberNotificationPermissionRequest(onResult: (granted: Boolean) -> Unit): () -> Unit = { onResult(false) }
