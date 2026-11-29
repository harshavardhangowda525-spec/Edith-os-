package com.infinitywebapps.edith.notify

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings as AndroidSettings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.infinitywebapps.edith.EdithApp
import com.infinitywebapps.edith.data.AppRuleDao
import com.infinitywebapps.edith.data.NotificationDao
import com.infinitywebapps.edith.data.NotificationEntity
import com.infinitywebapps.edith.data.SettingsStore
import com.infinitywebapps.edith.device.DeviceManager
import com.infinitywebapps.edith.protocol.DeliveryResult
import com.infinitywebapps.edith.protocol.MsgType
import com.infinitywebapps.edith.teleprompter.TeleprompterController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Applies [NotificationFilter] and forwards permitted previews to the glasses. */
class NotificationRouter(
    private val scope: CoroutineScope,
    private val device: DeviceManager,
    private val rules: AppRuleDao,
    private val dao: NotificationDao,
    private val settings: SettingsStore,
    private val prompter: TeleprompterController,
) {
    private val filter = NotificationFilter()
    private val lock = Mutex()

    suspend fun seedDefaults() = NotificationFilter.DEFAULT_APPS.forEach { rules.insertIfMissing(it) }

    fun submit(n: IncomingNotification, simulated: Boolean = false) = scope.launch {
        lock.withLock {
            val ruleMap = rules.snapshot().associateBy { it.pkg }
            val s = settings.value
            val tpActive = prompter.session.value?.playing == true
            var d = filter.decide(n, ruleMap, s, tpActive, device.status.value.connected)
            if (d.outcome == Outcome.IGNORED || d.outcome == Outcome.BLOCKED && ruleMap[n.pkg] == null) return@withLock
            if (d.outcome == Outcome.SENT) {
                val r = device.send(MsgType.NOTIFICATION, buildJsonObject {
                    put("app", d.app); put("title", d.title)
                    put("lines", buildJsonArray { d.lines.forEach { add(JsonPrimitive(it)) } })
                    put("dur", s.notifDurMs); put("pri", d.priority)
                })
                if (r !is DeliveryResult.Delivered) d = d.copy(outcome = Outcome.NOT_CONNECTED)
            }
            // Store only what is needed for the in-app list; masked content is not stored.
            dao.insert(NotificationEntity(pkg = n.pkg, appLabel = ruleMap[n.pkg]?.label ?: n.appLabel,
                title = if (d.masked) "" else n.title, text = if (d.masked) "" else n.text, postedAt = n.postedAt,
                priority = d.priority, masked = d.masked, outcome = d.outcome.name, simulated = simulated))
            dao.prune(System.currentTimeMillis() - s.notificationRetentionDays * 24 * 3600_000L)
        }
    }

    companion object {
        fun accessGranted(context: Context): Boolean {
            val flat = AndroidSettings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, EdithNotificationListener::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}

/**
 * Receives only what Android exposes to a notification listener the user explicitly enabled. It cannot read
 * full WhatsApp chats or Gmail inbox history.
 */
class EdithNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val graph = (applicationContext as EdithApp).graph
        val n = sbn.notification
        val extras = n.extras
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        graph.notificationRouter.submit(
            IncomingNotification(
                key = sbn.key, pkg = sbn.packageName, appLabel = label,
                title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "",
                text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: "",
                postedAt = sbn.postTime, isOngoing = sbn.isOngoing,
                isGroupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0, category = n.category,
            )
        )
        // Remember the app so the user can enable it later (disabled by default for unknown apps).
        graph.scope.launch { graph.db.appRules().insertIfMissing(com.infinitywebapps.edith.data.AppRuleEntity(sbn.packageName, label, false)) }
    }
}
