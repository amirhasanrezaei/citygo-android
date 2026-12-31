package com.citygo.app.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import com.citygo.app.BuildConfig
import com.citygo.app.MainActivity
import com.citygo.app.R
import com.citygo.app.domain.CityGoError
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class TestNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private val work get() = WorkManager.getInstance(context)

    fun schedule() {
        val periodic = PeriodicWorkRequestBuilder<NotificationWorker>(15, TimeUnit.MINUTES).setConstraints(network).build()
        work.enqueueUniquePeriodicWork("citygo-notification-inbox", ExistingPeriodicWorkPolicy.KEEP, periodic)
        wake()
    }

    fun wake() = enqueue("now", 0)
    fun wakeFromPush() = enqueue("push", 0, urgent = true)
    fun scheduleDemo() { enqueue("demo", 12) }
    fun scheduleBackgroundCheck() {
        enqueue("background-first", 5)
        enqueue("background-second", 25)
    }

    private fun enqueue(name: String, delay: Long, urgent: Boolean = false) {
        val task = OneTimeWorkRequestBuilder<NotificationWorker>().setConstraints(network)
            .setInitialDelay(delay, TimeUnit.SECONDS)
            .apply {
                if (urgent && Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            .build()
        work.enqueueUniqueWork("citygo-notification-$name", ExistingWorkPolicy.REPLACE, task)
    }

    fun canDisplay(): Boolean = manager.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    fun display(id: Long, language: String) {
        val locale = Locale.forLanguageTag(language)
        val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
        val strings = context.createConfigurationContext(config)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, strings.getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(strings.getString(R.string.notification_title))
            .setContentText(strings.getString(R.string.notification_body)).setContentIntent(open)
            .setOnlyAlertOnce(true).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        manager.notify(id.toString(), 1, notification)
    }

    fun clearDisplayed() { manager.cancelAll() }

    private companion object { const val CHANNEL = "citygo-test" }
}

class NotificationWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters), KoinComponent {
    private val local: LocalSettings by inject()
    private val api: Api by inject()
    private val notifications: TestNotifications by inject()

    override suspend fun doWork(): Result {
        val settings = local.values.first()
        val session = settings.session ?: return Result.success()
        return try {
            if (FirebaseApp.getApps(applicationContext).isNotEmpty()) {
                withTimeoutOrNull(4_000) { firebaseToken() }?.let { token ->
                    api.call(session.origin, "notifications/device", session.token, "PUT", json("token" to token))
                }
            }
            if (!notifications.canDisplay()) return Result.success()
            val messages = api.call(session.origin, "notifications", session.token).items { it.getLong("id") }
            for (id in messages) {
                val shown = local.whileActive(session) {
                    if (!notifications.canDisplay()) return@whileActive false
                    notifications.display(id, settings.language)
                    true
                } ?: false
                if (shown) api.call(session.origin, "notifications/$id", session.token, "DELETE")
            }
            Result.success()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (error is CityGoError && error.status == 401) return Result.success()
            if (BuildConfig.DEBUG) Log.w("CityGoNotifications", "Inbox check could not complete", error)
            Result.retry()
        }
    }

    private suspend fun firebaseToken(): String? = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            continuation.resume(if (task.isSuccessful) task.result else null)
        }
    }
}

class CityGoMessagingService : FirebaseMessagingService(), KoinComponent {
    private val notifications: TestNotifications by inject()
    override fun onNewToken(token: String) { notifications.wake() }
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["citygo"] == "inbox") notifications.wakeFromPush()
    }
}
