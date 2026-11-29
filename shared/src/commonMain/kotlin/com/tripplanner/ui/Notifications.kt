package com.tripplanner.ui

import androidx.compose.runtime.Composable

/**
 * Возвращает действие, которое спрашивает у пользователя разрешение показывать уведомления.
 * Если разрешение уже есть или платформе оно не нужно, [onResult] вызывается сразу.
 */
@Composable
expect fun rememberNotificationPermissionRequest(onResult: (granted: Boolean) -> Unit): () -> Unit
