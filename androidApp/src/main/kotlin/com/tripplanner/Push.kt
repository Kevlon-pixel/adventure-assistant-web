package com.tripplanner

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.tripplanner.AppGraph
import com.tripplanner.data.PushTokenSource
import com.tripplanner.data.PushUnavailableException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

private const val REMINDERS_CHANNEL = "reminders"

/** Токен устройства от Firebase Cloud Messaging. */
class FirebaseTokenSource : PushTokenSource {
    override suspend fun token(): String? = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            // Сбой (нет сервисов Google, нет сети) — не ошибка приложения: токена просто нет.
            continuation.resume(if (task.isSuccessful) task.result else null)
        }
    }

    override suspend fun reset() = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().deleteToken().addOnCompleteListener { task ->
            if (task.isSuccessful) {
                continuation.resume(Unit)
            } else {
                continuation.resumeWithException(task.exception ?: PushUnavailableException())
            }
        }
    }
}

/** Канал уведомлений: с Android 8 без него уведомления не показываются. */
fun createReminderChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val channel = NotificationChannel(
        REMINDERS_CHANNEL,
        context.getString(R.string.reminders_channel_name),
        NotificationManager.IMPORTANCE_HIGH,
    ).apply { description = context.getString(R.string.reminders_channel_description) }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
}

class PlannerMessagingService : FirebaseMessagingService() {
    /** Firebase выдал устройству новый токен — сообщаем его серверу. */
    override fun onNewToken(token: String) {
        val graph = AppGraph.instance
        graph.scope.launch { runCatching { graph.push.onTokenRefreshed(token) } }
    }

    /**
     * Сервер присылает сообщение из одних данных, уведомление собирается здесь —
     * поэтому оно выглядит одинаково, открыто приложение или нет.
     */
    override fun onMessageReceived(message: RemoteMessage) {
        if (!AppGraph.instance.push.accepting) return
        val title = message.data["title"] ?: return
        val body = message.data["body"]
        // Одному пункту расписания соответствует одно уведомление: повторное сообщение
        // о том же пункте заменяет прежнее, а не добавляется рядом.
        val notificationId = (message.data["item_id"] ?: title).hashCode()

        val openApp = PendingIntent.getActivity(
            this,
            notificationId,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, REMINDERS_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .apply { if (body != null) setContentText(body) }
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()

        val manager = NotificationManagerCompat.from(this)
        // Пользователь мог отозвать разрешение в настройках — тогда показывать нельзя.
        if (manager.areNotificationsEnabled()) {
            @Suppress("MissingPermission")
            manager.notify(notificationId, notification)
        }
    }
}
