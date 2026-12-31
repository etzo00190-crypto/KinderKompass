package de.kinderkompass.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object ReminderScheduler {
    private const val CHANNEL_ID = "kinderkompass_reminders"
    private const val REMINDER_TAG = "kinderkompass_scheduled_reminder"
    private val scheduleMutex = Mutex()

    internal suspend fun schedule(context: Context, tasks: List<TaskItem>, events: List<CalendarEntry>) =
        scheduleMutex.withLock {
            withContext(Dispatchers.IO) {
                createChannel(context)
                val manager = WorkManager.getInstance(context)
                // Erst das bestätigte Löschen abwarten, dann neue Erinnerungen einplanen.
                // So kann ein verzögerter Abbruch nicht die gerade neu angelegten Jobs löschen.
                manager.cancelAllWorkByTag(REMINDER_TAG).result.get()

                tasks.filter { !it.done && it.due.isNotBlank() }.forEach { task ->
            val payment = task.title.contains("zahlung", ignoreCase = true) ||
                task.title.contains("bezahlen", ignoreCase = true) ||
                task.title.contains("überweisen", ignoreCase = true)
            val offsets = if (payment) listOf(7L, 3L, 1L, 0L) else listOf(1L, 0L)
            offsets.forEach { days ->
                val body = when (days) {
                    7L -> "Zahlungsfrist in 7 Tagen"
                    3L -> "Zahlungsfrist in 3 Tagen"
                    1L -> if (payment) "Zahlungsfrist morgen" else "Aufgabe morgen fällig"
                    else -> if (payment) "Zahlungsfrist ist heute" else "Aufgabe ist heute fällig"
                }
                enqueue(context, "task_${task.id}_${days}", task.due, days)
            }
        }

                events.filter { it.date.isNotBlank() }.forEach { event ->
                    enqueue(context, "event_${event.id}_1", event.date, 1L)
                    enqueue(context, "event_${event.id}_0", event.date, 0L)
                }
            }
        }

    private fun enqueue(context: Context, uniqueName: String, rawDate: String, daysBefore: Long) {
        val date = DateNormalizer.parse(rawDate) ?: return
        val reminderDate = date.minusDays(daysBefore)
        val now = LocalDateTime.now(ZoneId.systemDefault())
        val delay = DateNormalizer.reminderDelayMillis(reminderDate, now) ?: return
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("id" to uniqueName.hashCode()))
            .addTag(REMINDER_TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, request).result.get()
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, if (AppLanguage.load(context) == AppLanguage.ENGLISH) "KinderKomPass reminders" else "KinderKomPass-Erinnerungen", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Keine Aufgaben-, Zahlungs- oder Termindetails in Benachrichtigungen speichern.
        val title = "KinderKomPass"
        val english = AppLanguage.load(applicationContext) == AppLanguage.ENGLISH
        val body = if (english) "You have a reminder. Open the app for more information." else "Eine Erinnerung steht an. Öffne die App für weitere Informationen."
        val publicBody = if (english) "You have a reminder." else "Eine Erinnerung steht an."
        val id = inputData.getInt("id", title.hashCode())
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openAppIntent = PendingIntent.getActivity(
            applicationContext,
            id,
            Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, "kinderkompass_reminders")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openAppIntent)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(applicationContext, "kinderkompass_reminders")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("KinderKomPass")
                    .setContentText(publicBody)
                    .build()
            )
            .build()
        if (Build.VERSION.SDK_INT < 33 || applicationContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            manager.notify(id, notification)
        }
        return Result.success()
    }
}
