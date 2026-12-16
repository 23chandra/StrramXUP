package com.example.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

class ScheduleReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Scheduled Stream Starting Soon"
        val platforms = intent.getStringExtra(EXTRA_PLATFORMS) ?: "Multi-Platform"
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 5100)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Scheduled Stream Reminders",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(ch)
        }

        val openIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Upcoming Live: $title")
            .setContentText("Ready to go live on $platforms")
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        nm.notify(notifId, notif)
    }

    companion object {
        const val CHANNEL_ID = "streamxup_schedule_reminders"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_PLATFORMS = "extra_platforms"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
    }
}

object ScheduleReminderScheduler {
    fun scheduleReminder(
        context: Context,
        scheduleId: String,
        title: String,
        platforms: String,
        triggerAtMs: Long
    ) {
        if (triggerAtMs <= System.currentTimeMillis()) return
        val alarmMgr = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val code = scheduleId.hashCode()
        val intent = Intent(context, ScheduleReminderReceiver::class.java).apply {
            putExtra(ScheduleReminderReceiver.EXTRA_TITLE, title)
            putExtra(ScheduleReminderReceiver.EXTRA_PLATFORMS, platforms)
            putExtra(ScheduleReminderReceiver.EXTRA_NOTIF_ID, code)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            code,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        alarmMgr.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
    }

    fun cancelReminder(context: Context, scheduleId: String) {
        val alarmMgr = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ScheduleReminderReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            context,
            scheduleId.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )
        if (pi != null) {
            alarmMgr.cancel(pi)
        }
    }
}
