package com.infinitywebapps.edith.command

import java.time.LocalDateTime

/** Deterministic intents. Hardware and routine actions never go to the AI provider. */
sealed interface Intent {
    val id: String
    data object ShowDashboard : Intent { override val id = "dashboard.show" }
    data object OpenTeleprompter : Intent { override val id = "teleprompter.open" }
    data object TpStart : Intent { override val id = "teleprompter.start" }
    data object TpPause : Intent { override val id = "teleprompter.pause" }
    data object TpContinue : Intent { override val id = "teleprompter.continue" }
    data object TpFaster : Intent { override val id = "teleprompter.faster" }
    data object TpSlower : Intent { override val id = "teleprompter.slower" }
    data object TpNext : Intent { override val id = "teleprompter.next" }
    data object TpPrev : Intent { override val id = "teleprompter.prev" }
    data object TpRestart : Intent { override val id = "teleprompter.restart" }
    data object TpStop : Intent { override val id = "teleprompter.stop" }
    data object ShowNotifications : Intent { override val id = "notifications.show" }
    data object ShowNextMeeting : Intent { override val id = "meeting.next" }
    data object ShowFollowups : Intent { override val id = "followups.show" }
    data class CreateReminder(val at: LocalDateTime, val text: String) : Intent { override val id = "reminder.create" }
    data class ReminderNeedsTime(val text: String) : Intent { override val id = "reminder.missing_time" }
    data object BrightnessUp : Intent { override val id = "display.brightness_up" }
    data object BrightnessDown : Intent { override val id = "display.brightness_down" }
    data object DisplayOff : Intent { override val id = "display.off" }
    data object DisplayOn : Intent { override val id = "display.on" }
    data object DeviceStatus : Intent { override val id = "device.status" }
    data object Sleep : Intent { override val id = "system.sleep" }
    data object Wake : Intent { override val id = "system.wake" }
    data object Dismiss : Intent { override val id = "overlay.dismiss" }
    data object Confirm : Intent { override val id = "confirm.yes" }
    data object Cancel : Intent { override val id = "confirm.no" }
    data class AiQuestion(val text: String) : Intent { override val id = "ai.question" }
    data object Empty : Intent { override val id = "empty" }
}

object CommandParser {
    private val wake = Regex("^(hey |ok |okay )?(edith|edit|eddie|editha)[,.!:]?\\s*")

    fun normalize(raw: String): String =
        raw.lowercase().replace(Regex("[’']"), "'").replace(Regex("[^a-z0-9:' ]"), " ")
            .replace(Regex("\\s+"), " ").trim().replace(wake, "").trim()

    private fun any(s: String, vararg patterns: String) = patterns.any { Regex("\\b(?:$it)\\b").containsMatchIn(s) }

    fun parse(raw: String, now: LocalDateTime = LocalDateTime.now()): Intent {
        val s = normalize(raw)
        if (s.isEmpty()) return Intent.Empty

        if (Regex("^(yes|yeah|yep|confirm|confirmed|do it|okay|ok|sure)$").matches(s)) return Intent.Confirm
        if (Regex("^(no|nope|cancel|stop that|never mind|nevermind)$").matches(s)) return Intent.Cancel

        if (any(s, "remind me", "set a reminder", "create a reminder", "add a reminder")) {
            val t = TimeParser.parse(s, now)
            val text = extractReminderText(s, t?.matched)
            return if (t != null) Intent.CreateReminder(t.at, text) else Intent.ReminderNeedsTime(text)
        }

        // meeting phrases contain "next", so they must be matched before teleprompter "next line"
        if (any(s, "next meeting", "next call", "next demo", "upcoming meeting", "my meeting", "calendar")) return Intent.ShowNextMeeting

        // teleprompter
        if (any(s, "open (the )?(teleprompter|prompter)", "show (the )?(teleprompter|prompter|script)")) return Intent.OpenTeleprompter
        if (any(s, "start scrolling", "start (the )?(teleprompter|prompter|script)", "begin scrolling", "scroll")) {
            if (any(s, "faster", "speed up")) return Intent.TpFaster
            if (any(s, "slower", "slow down")) return Intent.TpSlower
            return Intent.TpStart
        }
        if (any(s, "faster", "speed up")) return Intent.TpFaster
        if (any(s, "slow down", "slower")) return Intent.TpSlower
        if (any(s, "next line", "next", "skip line")) return Intent.TpNext
        if (any(s, "previous line", "previous", "go back", "back one line", "last line")) return Intent.TpPrev
        if (any(s, "restart", "from the (top|beginning|start)", "start over")) return Intent.TpRestart
        if (any(s, "stop (the )?(teleprompter|prompter|script)", "close (the )?(teleprompter|prompter)")) return Intent.TpStop
        if (any(s, "continue", "resume", "carry on", "keep going")) return Intent.TpContinue
        if (Regex("^(pause|hold|hold on|wait|stop)$").matches(s) || any(s, "pause")) return Intent.TpPause

        // display / system
        if (any(s, "turn off (the )?(display|screen)", "display off", "screen off", "blank (the )?(display|screen)")) return Intent.DisplayOff
        if (any(s, "turn on (the )?(display|screen)", "display on", "screen on")) return Intent.DisplayOn
        if (any(s, "increase (the )?brightness", "brighter", "brightness up", "more brightness")) return Intent.BrightnessUp
        if (any(s, "decrease (the )?brightness", "reduce (the )?brightness", "dimmer", "dim (the )?(display|screen)", "brightness down", "less brightness")) return Intent.BrightnessDown
        if (any(s, "go to sleep", "sleep", "sleep mode")) return Intent.Sleep
        if (any(s, "wake up", "wake")) return Intent.Wake
        if (any(s, "device status", "hardware status", "diagnostics", "diagnose", "system status", "battery")) return Intent.DeviceStatus
        if (any(s, "dismiss", "close (this|that|it)", "clear (this|that|it)", "got it")) return Intent.Dismiss

        // information
        if (any(s, "dashboard", "home screen", "show (me )?home", "overview")) return Intent.ShowDashboard
        if (any(s, "notifications", "alerts", "messages")) return Intent.ShowNotifications
        if (any(s, "next meeting", "next call", "next demo", "upcoming meeting", "my meeting", "calendar")) return Intent.ShowNextMeeting
        if (any(s, "follow ups", "followups", "follow up", "client tasks", "clients")) return Intent.ShowFollowups

        return Intent.AiQuestion(raw.trim().replace(wake, ""))
    }

    private fun extractReminderText(s: String, matchedTime: String?): String {
        var t = s.replace(Regex("^.*?(remind me|set a reminder|create a reminder|add a reminder)( to| about| that)?"), "")
        if (matchedTime != null) t = t.replace(TimeParser.normalizeNumbers(matchedTime), " ")
        t = TimeParser.normalizeNumbers(t)
            .replace(Regex("\\b(at|on|in|tomorrow|today|tonight|this evening|morning)\\b"), " ")
            .replace(Regex("\\b\\d{1,2}(:\\d{2})?\\s*(am|pm)?\\b"), " ")
            .replace(Regex("^\\s*(to|about|that)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
        return t.ifEmpty { "Reminder" }.replaceFirstChar { it.uppercase() }
    }
}
