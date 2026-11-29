package com.infinitywebapps.edith

import com.infinitywebapps.edith.data.Recurrence
import com.infinitywebapps.edith.reminders.RecurrenceRules
import com.infinitywebapps.edith.teleprompter.TeleprompterController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

class RecurrenceAndPrompterTest {
    private val z = ZoneOffset.UTC
    private fun t(d: Int, h: Int) = ZonedDateTime.of(2026, 11, d, h, 0, 0, 0, z).toInstant().toEpochMilli()
    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(z)

    @Test fun noneHasNoNext() = assertNull(RecurrenceRules.next(t(27, 9), Recurrence.NONE, t(29, 12), z))

    @Test fun dailyRollsPastNow() = assertEquals(t(30, 9), RecurrenceRules.next(t(20, 9), Recurrence.DAILY, t(29, 12), z))

    @Test fun weekdaysSkipWeekend() {
        // 2026-11-27 is a Friday
        val n = RecurrenceRules.next(t(27, 9), Recurrence.WEEKDAYS, t(27, 10), z)!!
        assertEquals(DayOfWeek.MONDAY, day(n).dayOfWeek)
    }

    @Test fun weeklyAndMonthly() {
        assertEquals(t(29, 9) + 0, RecurrenceRules.next(t(22, 9), Recurrence.WEEKLY, t(28, 9), z))
        assertEquals(12, day(RecurrenceRules.next(t(15, 9), Recurrence.MONTHLY, t(29, 9), z)!!).monthValue)
    }

    @Test fun overdue() {
        assertTrue(RecurrenceRules.isOverdue(1000, false, 2000))
        assertTrue(!RecurrenceRules.isOverdue(1000, true, 2000))
    }

    @Test fun intervalTracksWpm() {
        val lines = List(10) { "four words per line" }
        assertEquals(1714, TeleprompterController.intervalFor(lines, 140))
        assertEquals(6000, TeleprompterController.intervalFor(lines, 1)) // wpm clamped to 40
        assertEquals(2000, TeleprompterController.intervalFor(emptyList(), 140))
    }
}
