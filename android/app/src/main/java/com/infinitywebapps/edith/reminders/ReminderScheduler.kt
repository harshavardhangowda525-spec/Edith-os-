package com.infinitywebapps.edith.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.infinitywebapps.edith.EdithApp
import com.infinitywebapps.edith.R
import com.infinitywebapps.edith.data.ReminderDao
import com.infinitywebapps.edith.data.ReminderEntity
import com.infinitywebapps.edith.oled.TextLayout
import com.infinitywebapps.edith.protocol.MsgType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Schedules reminders with AlarmManager. Uses exact alarms when the user granted SCHEDULE_EXACT_ALARM
 * (Android 12+); otherwise a 1-minute window alarm and the UI explains the reduced precision.
 */
class ReminderScheduler(private val context: Context, private val dao: ReminderDao) {
    private val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    val exactAllowed: Boolean get() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_reminders), NotificationManager.IMPORTANCE_HIGH))
        }
    }

    private fun pi(id: Long): PendingIntent = PendingIntent.getBroadcast(
        context, id.toInt(), Intent(context, ReminderReceiver::class.java).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(r: ReminderEntity) {
        if (r.done) { cancel(r.id); return }
        val at = r.snoozedUntil ?: r.triggerAt
        if (exactAllowed) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(r.id))
        else alarms.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000, pi(r.id))
    }

    fun cancel(id: Long) = alarms.cancel(pi(id))

    suspend fun rescheduleAll() = dao.pending().forEach { schedule(it) }

    suspend fun create(r: ReminderEntity): Long {
        val id = dao.insert(r)
        schedule(r.copy(id = id))
        return id
    }

    suspend fun complete(r: ReminderEntity) {
        val next = RecurrenceRules.next(r.triggerAt, r.recurrence, System.currentTimeMillis())
        if (next != null) {
            val upd = r.copy(triggerAt = next, snoozedUntil = null)
            dao.update(upd); schedule(upd)
        } else {
            dao.update(r.copy(done = true, completedAt = System.currentTimeMillis(), snoozedUntil = null)); cancel(r.id)
        }
    }

    suspend fun snooze(r: ReminderEntity, minutes: Int = 10) {
        val upd = r.copy(snoozedUntil = System.currentTimeMillis() + minutes * 60_000L)
        dao.update(upd); schedule(upd)
    }

    suspend fun delete(r: ReminderEntity) { cancel(r.id); dao.delete(r) }

    companion object {
        const val CHANNEL = "reminders"
        const val EXTRA_ID = "reminder_id"
        const val ACTION_DONE = "com.infinitywebapps.edith.REMINDER_DONE"
        const val ACTION_SNOOZE = "com.infinitywebapps.edith.REMINDER_SNOOZE"
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}

/** Fires a due reminder: phone notification (if permitted) + glasses popup (if connected). */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(ReminderScheduler.EXTRA_ID, -1)
        if (id < 0) return
        val graph = (context.applicationContext as EdithApp).graph
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val r = graph.db.reminders().get(id) ?: return@launch
                when (intent.action) {
                    ReminderScheduler.ACTION_DONE -> { graph.reminders.complete(r); NotificationManagerCompat.from(context).cancel(id.toInt()); return@launch }
                    ReminderScheduler.ACTION_SNOOZE -> { graph.reminders.snooze(r); NotificationManagerCompat.from(context).cancel(id.toInt()); return@launch }
                }
                if (r.done) return@launch
                postPhoneNotification(context, r)
                val time = Instant.ofEpochMilli(r.triggerAt).atZone(ZoneId.systemDefault()).format(ReminderScheduler.TIME)
                graph.device.send(MsgType.REMINDER, buildJsonObject {
                    put("id", "r$id"); put("title", TextLayout.fit(r.title.uppercase(), widthPx = 128)); put("time", time)
                    put("lines", buildJsonArray { TextLayout.clamp(listOf(r.client, r.notes).filter { it.isNotBlank() }.joinToString(" - "), 2).forEach { add(JsonPrimitive(it)) } })
                    put("pri", maxOf(2, r.priority))
                })
                // Recurring reminders roll forward automatically; one-time ones stay pending until marked done.
                if (r.recurrence != com.infinitywebapps.edith.data.Recurrence.NONE) graph.reminders.complete(r)
            } finally {
                pending.finish()
            }
        }
    }

    private fun postPhoneNotification(context: Context, r: ReminderEntity) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        fun action(a: String) = PendingIntent.getBroadcast(
            context, (r.id * 10 + a.length).toInt(), Intent(context, ReminderReceiver::class.java).setAction(a).putExtra(ReminderScheduler.EXTRA_ID, r.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(r.title)
            .setContentText(listOf(r.client, r.notes).filter { it.isNotBlank() }.joinToString(" - ").ifEmpty { "EDITH reminder" })
            .setPriority(if (r.priority >= 2) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .addAction(0, "Done", action(ReminderScheduler.ACTION_DONE))
            .addAction(0, "Snooze 10 min", action(ReminderScheduler.ACTION_SNOOZE))
            .setAutoCancel(true)
            .build()
        try { nm.notify(r.id.toInt(), n) } catch (_: SecurityException) { /* POST_NOTIFICATIONS not granted */ }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = (context.applicationContext as EdithApp).graph
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch { try { graph.reminders.rescheduleAll() } finally { pending.finish() } }
    }
}
