package com.infinitywebapps.edith

import com.infinitywebapps.edith.command.CommandParser
import com.infinitywebapps.edith.command.Intent
import com.infinitywebapps.edith.command.TimeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class CommandParserTest {
    private val now = LocalDateTime.of(2026, 11, 29, 14, 0)
    private fun p(s: String) = CommandParser.parse(s, now)

    @Test fun specCommandsMapToDeterministicIntents() {
        val cases = mapOf(
            "EDITH, show my dashboard" to Intent.ShowDashboard, "EDITH, open the teleprompter" to Intent.OpenTeleprompter,
            "EDITH, start scrolling" to Intent.TpStart, "EDITH, pause" to Intent.TpPause, "EDITH, continue" to Intent.TpContinue,
            "EDITH, scroll faster" to Intent.TpFaster, "EDITH, slow down" to Intent.TpSlower, "EDITH, next line" to Intent.TpNext,
            "EDITH, previous line" to Intent.TpPrev, "EDITH, show my notifications" to Intent.ShowNotifications,
            "EDITH, show my next meeting" to Intent.ShowNextMeeting, "EDITH, show my client follow-ups" to Intent.ShowFollowups,
            "EDITH, increase brightness" to Intent.BrightnessUp, "EDITH, decrease brightness" to Intent.BrightnessDown,
            "EDITH, turn off the display" to Intent.DisplayOff, "EDITH, show device status" to Intent.DeviceStatus,
            "EDITH, go to sleep" to Intent.Sleep, "yes" to Intent.Confirm, "cancel" to Intent.Cancel,
        )
        cases.forEach { (text, want) -> assertEquals(text, want, p(text)) }
    }

    @Test fun reminderAtSixPm() {
        val i = p("EDITH, remind me at six PM") as Intent.CreateReminder
        assertEquals(LocalDateTime.of(2026, 11, 29, 18, 0), i.at)
    }

    @Test fun reminderWithTextAndTime() {
        val i = p("remind me to call the new client at 6:30 pm") as Intent.CreateReminder
        assertEquals(LocalDateTime.of(2026, 11, 29, 18, 30), i.at)
        assertEquals("Call the new client", i.text)
    }

    @Test fun reminderWithoutTimeAsksForTime() = assertTrue(p("remind me to send the invoice") is Intent.ReminderNeedsTime)

    @Test fun unknownGoesToAiNotHardware() = assertTrue(p("EDITH, what's a good subject line for a proposal email?") is Intent.AiQuestion)

    @Test fun emptyInput() = assertEquals(Intent.Empty, p("   "))

    @Test fun timeParserVariants() {
        assertEquals(LocalDateTime.of(2026, 11, 29, 14, 20), TimeParser.parse("in 20 minutes", now)!!.at)
        assertEquals(LocalDateTime.of(2026, 11, 29, 16, 0), TimeParser.parse("in two hours", now)!!.at)
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 30), TimeParser.parse("tomorrow at 9:30 am", now)!!.at)
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 0), TimeParser.parse("at 9 am", now)!!.at) // passed today -> tomorrow
        assertEquals(LocalDateTime.of(2026, 11, 29, 18, 45), TimeParser.parse("at 18:45", now)!!.at)
        assertEquals(LocalDateTime.of(2026, 11, 30, 0, 0), TimeParser.parse("at midnight", now)!!.at)
        assertEquals(LocalDateTime.of(2026, 11, 29, 19, 0), TimeParser.parse("tonight at seven", now)!!.at)
        assertNull(TimeParser.parse("whenever", now))
        assertNull(TimeParser.parse("at 13 pm", now))
    }
}
