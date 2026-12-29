package de.kinderkompass.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

internal object ReminderScheduler {
    private const val CHANNEL_ID = "kinderkompass_reminders"
    private const val REMINDER_TAG = "kinderkompass_scheduled_reminder"

    internal fun schedule(context: Context, tasks: List<TaskItem>, events: List<CalendarEntry>) {
        createChannel(context)
        // Entfernt auch Erinnerungen zu gelöschten oder erledigten Einträgen.
        // WorkManager verarbeitet die Cancellation vor den anschließend eingereihten Arbeiten.
        WorkManager.getInstance(context).cancelAllWorkByTag(REMINDER_TAG)
        tasks.filter { !it.done && it.due.isNotBlank() }.forEach { task ->
            val days = if (task.title.contains("Zahlung", ignoreCase = true) || task.title.contains("bezahlen", ignoreCase = true)) 3L else 1L
            enqueue(context, "task_${task.id}_${days}", task.title, task.due, days,
                if (days == 3L) "Zahlungsfrist in 3 Tagen" else "Aufgabe morgen fällig")
        }
        events.filter { it.date.isNotBlank() }.forEach { event ->
            enqueue(context, "event_${event.id}", event.title, event.date, 1L, "Termin ist morgen")
        }
    }

    private fun enqueue(context: Context, uniqueName: String, title: String, rawDate: String, daysBefore: Long, body: String) {
        val date = parseDate(rawDate) ?: return
        val reminderDate = date.minusDays(daysBefore)
        val trigger = LocalDateTime.of(reminderDate, LocalTime.of(9, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val delay = trigger - System.currentTimeMillis()
        if (delay <= 0L) return
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("title" to title, "body" to body, "id" to uniqueName.hashCode()))
            .addTag(REMINDER_TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, request)
    }

    private fun parseDate(value: String): LocalDate? {
        val text = value.trim()
        val patterns = listOf("d.M.uuuu", "dd.MM.uuuu", "uuuu-MM-dd", "d.M.uu", "dd.MM.yy")
        for (pattern in patterns) {
            try { return LocalDate.parse(text, DateTimeFormatter.ofPattern(pattern)) } catch (_: Exception) { }
        }
        val short = Regex("""^(\\d{1,2})\\.(\\d{1,2})\\.?$""").matchEntire(text)
        if (short != null) {
            val day = short.groupValues[1].toInt()
            val month = short.groupValues[2].toInt()
            val today = LocalDate.now()
            return try {
                var candidate = LocalDate.of(today.year, month, day)
                if (candidate.isBefore(today)) candidate = candidate.plusYears(1)
                candidate
            } catch (_: Exception) { null }
        }
        return null
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "KinderKomPass-Erinnerungen", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val title = inputData.getString("title") ?: "KinderKomPass"
        val body = inputData.getString("body") ?: "Eine Erinnerung steht an."
        val id = inputData.getInt("id", title.hashCode())
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(applicationContext, "kinderkompass_reminders")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        if (Build.VERSION.SDK_INT < 33 || applicationContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            manager.notify(id, notification)
        }
        return Result.success()
    }
}
