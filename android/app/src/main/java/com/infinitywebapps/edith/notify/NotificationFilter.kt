package com.infinitywebapps.edith.notify

import com.infinitywebapps.edith.data.AppRuleEntity
import com.infinitywebapps.edith.data.Settings
import com.infinitywebapps.edith.data.TeleprompterNotifPolicy
import com.infinitywebapps.edith.oled.TextLayout
import java.time.Instant
import java.time.ZoneId

data class IncomingNotification(
    val key: String, val pkg: String, val appLabel: String, val title: String, val text: String,
    val postedAt: Long, val isOngoing: Boolean = false, val isGroupSummary: Boolean = false, val category: String? = null,
)

enum class Outcome { SENT, HELD, QUIET_HOURS, BLOCKED, DUPLICATE, NOT_CONNECTED, IGNORED }

data class Decision(
    val outcome: Outcome, val priority: Int, val masked: Boolean,
    val app: String = "", val title: String = "", val lines: List<String> = emptyList(),
)

/** Pure decision logic for forwarding Android notifications to the glasses. Unit-tested. */
class NotificationFilter(private val zone: ZoneId = ZoneId.systemDefault()) {
    private data class Seen(val pkg: String, val title: String, val text: String, val at: Long)
    private val recent = ArrayDeque<Seen>()
    private val groupCounts = HashMap<String, Pair<Long, Int>>()

    companion object {
        const val DUP_WINDOW_MS = 60_000L
        const val GROUP_WINDOW_MS = 10_000L
        val DEFAULT_APPS = listOf(
            AppRuleEntity("com.whatsapp", "WhatsApp", true, 1, true),
            AppRuleEntity("com.whatsapp.w4b", "WhatsApp Business", true, 1, true),
            AppRuleEntity("com.google.android.gm", "Gmail", true, 1, true),
            AppRuleEntity("com.google.android.calendar", "Google Calendar", true, 2, false),
            AppRuleEntity("com.google.android.apps.messaging", "Messages", true, 1, true),
            AppRuleEntity("com.android.mms", "Messaging", true, 1, true),
        )
        private val CHIPS = mapOf(
            "com.whatsapp" to "WA", "com.whatsapp.w4b" to "WB", "com.google.android.gm" to "GM",
            "com.google.android.calendar" to "CA", "com.google.android.apps.messaging" to "SM", "com.android.mms" to "SM",
        )
        fun chip(pkg: String, label: String) = CHIPS[pkg] ?: label.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { "AP" }
    }

    fun inQuietHours(s: Settings, now: Long): Boolean {
        if (!s.quietHoursEnabled) return false
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val m = t.hour * 60 + t.minute
        return if (s.quietStartMin <= s.quietEndMin) m in s.quietStartMin until s.quietEndMin
        else m >= s.quietStartMin || m < s.quietEndMin
    }

    fun decide(n: IncomingNotification, rules: Map<String, AppRuleEntity>, s: Settings, teleprompterActive: Boolean, connected: Boolean): Decision {
        if (n.isOngoing || n.isGroupSummary) return Decision(Outcome.IGNORED, 0, true)
        if (!s.notificationsEnabled) return Decision(Outcome.BLOCKED, 0, true)
        val rule = rules[n.pkg]
        if (rule == null || !rule.enabled) return Decision(Outcome.BLOCKED, 0, true)
        val pri = rule.priority
        val masked = s.maskSensitive && rule.mask

        if (s.suppressDuplicates) {
            while (recent.isNotEmpty() && n.postedAt - recent.first().at > DUP_WINDOW_MS) recent.removeFirst()
            if (recent.any { it.pkg == n.pkg && it.title == n.title && it.text == n.text }) return Decision(Outcome.DUPLICATE, pri, masked)
            recent.addLast(Seen(n.pkg, n.title, n.text, n.postedAt))
        }

        var count = 1
        if (s.groupByApp) {
            val prev = groupCounts[n.pkg]
            count = if (prev != null && n.postedAt - prev.first <= GROUP_WINDOW_MS) prev.second + 1 else 1
            groupCounts[n.pkg] = n.postedAt to count
        }
        val label = TextLayout.sanitize(rule.label).uppercase()
        val title = TextLayout.fit(if (count > 1) "$label - $count" else label, widthPx = 90)
        val lines = if (masked) listOf("Content hidden", "Read on your phone")
        else TextLayout.clamp(listOf(n.title, n.text).filter { it.isNotBlank() }.joinToString(": "), 3, widthPx = 120)
        val d = Decision(Outcome.SENT, pri, masked, chip(n.pkg, rule.label), title, lines)

        if (inQuietHours(s, n.postedAt) && pri < 2) return d.copy(outcome = Outcome.QUIET_HOURS)
        if (teleprompterActive) when (s.duringTeleprompter) {
            TeleprompterNotifPolicy.HOLD_ALL -> return d.copy(outcome = Outcome.HELD)
            TeleprompterNotifPolicy.URGENT_ONLY -> if (pri < 2) return d.copy(outcome = Outcome.HELD)
            TeleprompterNotifPolicy.SHOW_ALL -> {}
        }
        if (!connected) return d.copy(outcome = Outcome.NOT_CONNECTED)
        return d
    }
}
