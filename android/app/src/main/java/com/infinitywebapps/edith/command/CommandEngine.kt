package com.infinitywebapps.edith.command

import com.infinitywebapps.edith.ai.AiClient
import com.infinitywebapps.edith.ai.AiResult
import com.infinitywebapps.edith.business.BusinessHub
import com.infinitywebapps.edith.business.SourceState
import com.infinitywebapps.edith.data.CommandDao
import com.infinitywebapps.edith.data.CommandEntity
import com.infinitywebapps.edith.data.NotificationDao
import com.infinitywebapps.edith.data.ReminderDao
import com.infinitywebapps.edith.data.ReminderEntity
import com.infinitywebapps.edith.data.ScriptDao
import com.infinitywebapps.edith.data.SettingsStore
import com.infinitywebapps.edith.device.DeviceManager
import com.infinitywebapps.edith.oled.TextLayout
import com.infinitywebapps.edith.oled.TpAction
import com.infinitywebapps.edith.protocol.DeliveryResult
import com.infinitywebapps.edith.protocol.MsgType
import com.infinitywebapps.edith.reminders.ReminderScheduler
import com.infinitywebapps.edith.teleprompter.TeleprompterController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class CommandOutcome(val intent: String, val message: String, val success: Boolean, val awaitingConfirmation: Boolean = false)

data class PendingAction(val description: String, val intent: Intent, val createdAt: Long)

/**
 * Executes parsed intents. Deterministic for hardware/routine actions; the optional AI provider handles open
 * questions. Actions that create or change records require confirmation. Every command is logged with its
 * real result (delivery failures are reported, never hidden).
 */
class CommandEngine(
    private val device: DeviceManager,
    private val prompter: TeleprompterController,
    private val reminders: ReminderScheduler,
    private val reminderDao: ReminderDao,
    private val business: BusinessHub,
    private val notifications: NotificationDao,
    private val history: CommandDao,
    private val scripts: ScriptDao,
    private val ai: AiClient,
    private val settings: SettingsStore,
) {
    private val _pending = MutableStateFlow<PendingAction?>(null)
    val pending: StateFlow<PendingAction?> = _pending
    private val _last = MutableStateFlow<CommandOutcome?>(null)
    val last: StateFlow<CommandOutcome?> = _last
    private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

    suspend fun execute(text: String, source: String): CommandOutcome {
        val t0 = System.currentTimeMillis()
        val intent = CommandParser.parse(text, LocalDateTime.now())
        val timeout = if (intent is Intent.AiQuestion) 60_000L else 10_000L
        val out = withTimeoutOrNull(timeout) { run(intent) } ?: CommandOutcome(intent.id, "Timed out", false)
        if (intent !is Intent.Empty) {
            history.insert(CommandEntity(at = t0, transcript = text, intent = intent.id, result = out.message, success = out.success,
                durationMs = System.currentTimeMillis() - t0, source = if (device.status.value.simulated) "$source (simulated device)" else source))
        }
        _last.value = out
        return out
    }

    private fun ok(i: Intent, r: DeliveryResult, msg: String) =
        if (r is DeliveryResult.Delivered) CommandOutcome(i.id, msg, true) else CommandOutcome(i.id, "$msg - not shown: ${device.describe(r)}", false)

    private suspend fun text(title: String, body: String, maxLines: Int = 5) = device.send(MsgType.TEXT, buildJsonObject {
        put("title", TextLayout.fit(title.uppercase(), widthPx = 90))
        put("lines", buildJsonArray { TextLayout.clamp(body, maxLines).forEach { add(JsonPrimitive(it)) } })
    })

    private suspend fun run(i: Intent): CommandOutcome = when (i) {
        Intent.Empty -> CommandOutcome(i.id, "Nothing heard", false)
        Intent.ShowDashboard -> ok(i, device.send(MsgType.DASHBOARD, dashboardPayload()), "Dashboard shown")
        Intent.OpenTeleprompter -> {
            val r = if (prompter.session.value != null) device.send(MsgType.SHOW_SCREEN, buildJsonObject { put("screen", "teleprompter") })
            else scripts.all().first().firstOrNull()?.let { prompter.load(it) } ?: return CommandOutcome(i.id, "No scripts saved yet", false)
            ok(i, r, "Teleprompter open")
        }
        Intent.TpStart, Intent.TpContinue -> prompterOr(i) { prompter.control(TpAction.PLAY) }
        Intent.TpPause -> prompterOr(i) { prompter.control(TpAction.PAUSE) }
        Intent.TpNext -> prompterOr(i) { prompter.control(TpAction.NEXT) }
        Intent.TpPrev -> prompterOr(i) { prompter.control(TpAction.PREV) }
        Intent.TpRestart -> prompterOr(i) { prompter.control(TpAction.RESTART) }
        Intent.TpStop -> prompterOr(i) { prompter.control(TpAction.STOP) }
        Intent.TpFaster -> prompterOr(i) { prompter.faster() }
        Intent.TpSlower -> prompterOr(i) { prompter.slower() }
        Intent.ShowNotifications -> {
            val recent = notifications.recent().first().filter { it.outcome == "SENT" || it.outcome == "HELD" }.take(4)
            val body = if (recent.isEmpty()) "No recent notifications" else recent.joinToString("\n") {
                TextLayout.fit(if (it.masked) "${it.appLabel}: new" else "${it.appLabel}: ${it.title}")
            }
            ok(i, text("Alerts", body), "Notifications shown")
        }
        Intent.ShowNextMeeting -> {
            val snap = business.refresh()
            val m = snap.nextMeeting
            val cal = snap.sources.firstOrNull { it.id == "calendar" }
            if (m == null) {
                val why = if (snap.simulated || cal?.state == SourceState.CONNECTED) "No upcoming meetings" else "Calendar not connected"
                ok(i, text("Next", why), why)
            } else {
                val start = Instant.ofEpochMilli(m.startAt).atZone(ZoneId.systemDefault())
                val mins = Duration.between(Instant.now(), Instant.ofEpochMilli(m.startAt)).toMinutes()
                val inText = when { mins <= 0 -> "NOW"; mins < 60 -> "IN ${mins}M"; else -> "IN ${mins / 60}H${"%02d".format(mins % 60)}" }
                val dur = m.endAt?.let { (it - m.startAt) / 60000 }
                ok(i, device.send(MsgType.MEETING, buildJsonObject {
                    put("time", start.format(hhmm)); put("in", inText); put("title", TextLayout.fit(m.title))
                    put("sub", TextLayout.fit(listOfNotNull(if (m.isMeet) "Google Meet" else m.location.ifBlank { null }, dur?.let { "$it min" }).joinToString(" - ")))
                    put("progress", if (mins >= 240 || mins < 0) 0 else (100 - mins * 100 / 240).toInt())
                }), "Next meeting: ${m.title}")
            }
        }
        Intent.ShowFollowups -> {
            val snap = business.refresh()
            val items = snap.data.followUps.sortedBy { it.done }.take(3)
            val connected = snap.simulated || snap.sources.any { it.id in setOf("lead_os", "crm", "orbit") && it.state == SourceState.CONNECTED }
            if (!connected) ok(i, text("Clients", "Lead OS / CRM not connected"), "Follow-up source not connected")
            else ok(i, device.send(MsgType.FOLLOWUPS, buildJsonObject {
                put("items", buildJsonArray { items.forEach { f -> add(buildJsonObject { put("text", TextLayout.fit("${f.action} - ${f.client}", widthPx = 108)); put("done", f.done); put("urgent", f.urgent) }) } })
            }), "${items.count { !it.done }} follow-ups shown")
        }
        is Intent.ReminderNeedsTime -> ok(i, text("Reminder", "When? Say e.g. remind me at six pm to ${i.text.lowercase()}"), "Reminder needs a time")
        is Intent.CreateReminder -> {
            val desc = "${i.text} at ${i.at.format(hhmm)}${if (i.at.toLocalDate() != LocalDateTime.now().toLocalDate()) " " + i.at.toLocalDate() else ""}"
            _pending.value = PendingAction("Create reminder: $desc", i, System.currentTimeMillis())
            text("Confirm", "Reminder: $desc\nSay YES or NO", 5)
            CommandOutcome(i.id, "Confirm reminder: $desc", true, awaitingConfirmation = true)
        }
        Intent.Confirm -> confirm()
        Intent.Cancel -> { val had = _pending.value != null; _pending.value = null; text("EDITH", if (had) "Cancelled" else "Nothing to cancel"); CommandOutcome(i.id, if (had) "Cancelled" else "Nothing pending", had) }
        Intent.BrightnessUp, Intent.BrightnessDown -> {
            val b = (settings.value.brightness + if (i == Intent.BrightnessUp) 40 else -40).coerceIn(10, 255)
            settings.update { it.copy(brightness = b) }
            ok(i, device.send(MsgType.CONFIG_SET, buildJsonObject { put("brightness", b) }), "Brightness ${b * 100 / 255}%")
        }
        Intent.DisplayOff -> ok(i, system("display_off"), "Display off")
        Intent.DisplayOn -> ok(i, system("display_on"), "Display on")
        Intent.Sleep -> ok(i, system("sleep"), "Sleeping")
        Intent.Wake -> ok(i, system("wake"), "Awake")
        Intent.Dismiss -> ok(i, system("dismiss"), "Dismissed")
        Intent.DeviceStatus -> ok(i, device.send(MsgType.SHOW_SCREEN, buildJsonObject { put("screen", "diagnostics") }), "Device status shown")
        is Intent.AiQuestion -> {
            device.send(MsgType.VOICE_STATE, buildJsonObject { put("state", "processing"); put("text", TextLayout.sanitize(i.text).take(43)) })
            val r = ai.ask(i.text)
            device.send(MsgType.VOICE_STATE, buildJsonObject { put("state", "idle") })
            when (r) {
                is AiResult.Answer -> ok(i, device.send(MsgType.AI_RESPONSE, buildJsonObject {
                    put("pages", buildJsonArray { TextLayout.pages(r.text).forEach { p -> add(buildJsonArray { p.forEach { add(JsonPrimitive(it)) } }) } })
                }), r.text)
                is AiResult.NotConfigured -> { text("EDITH", "Not a known command. ${r.reason}."); CommandOutcome(i.id, "Not understood (${r.reason})", false) }
                is AiResult.Failed -> { text("AI", r.reason); CommandOutcome(i.id, r.reason, false) }
            }
        }
    }

    private suspend fun system(action: String) = device.send(MsgType.SYSTEM, buildJsonObject { put("action", action) })

    private suspend fun prompterOr(i: Intent, block: suspend () -> DeliveryResult): CommandOutcome {
        if (prompter.session.value == null) return CommandOutcome(i.id, "No script loaded - open the teleprompter first", false)
        return ok(i, block(), i.id.substringAfter('.').replaceFirstChar { it.uppercase() })
    }

    suspend fun confirm(): CommandOutcome {
        val p = _pending.value ?: return CommandOutcome(Intent.Confirm.id, "Nothing to confirm", false)
        _pending.value = null
        val i = p.intent
        if (i is Intent.CreateReminder) {
            val at = i.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            reminders.create(ReminderEntity(title = i.text, triggerAt = at, createdByVoice = true))
            val r = text("Reminder set", "${i.text}\n${i.at.format(hhmm)}")
            return ok(i, r, "Reminder set for ${i.at.format(hhmm)}")
        }
        return CommandOutcome(i.id, "Nothing to do", false)
    }

    /** Dashboard built only from real sources (or labelled sample data in simulation). */
    suspend fun dashboardPayload(): JsonObject {
        val snap = business.refresh()
        val now = System.currentTimeMillis()
        val pendingReminders = reminderDao.pending().count { it.triggerAt < now + 24 * 3600_000L }
        val alerts = notifications.recent().first().count { now - it.postedAt < 24 * 3600_000L && (it.outcome == "SENT" || it.outcome == "HELD") }
        val m = snap.nextMeeting
        val meetTime = m?.let { Instant.ofEpochMilli(it.startAt).atZone(ZoneId.systemDefault()).format(hhmm) }
        return buildJsonObject {
            put("tiles", buildJsonArray {
                add(buildJsonObject { put("icon", "cal"); put("value", meetTime ?: "--:--"); put("label", "MEET") })
                add(buildJsonObject { put("icon", "bell"); put("value", alerts.toString()); put("label", "ALERTS") })
                add(buildJsonObject { put("icon", "check"); put("value", (pendingReminders + snap.openFollowUps.size).toString()); put("label", "TASKS") })
            })
            put("footer", TextLayout.fit(m?.let { "NEXT: ${it.title}" } ?: "NO MEETINGS"))
            put("alerts", alerts)
            put("next", meetTime ?: "")
        }
    }
}
