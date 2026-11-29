package com.infinitywebapps.edith.reminders

import com.infinitywebapps.edith.data.Recurrence
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

object RecurrenceRules {
    /** Next occurrence strictly after [after] for a reminder originally scheduled at [triggerAt]. */
    fun next(triggerAt: Long, rule: Recurrence, after: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (rule == Recurrence.NONE) return null
        var t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(triggerAt), zone)
        val limit = Instant.ofEpochMilli(after)
        var guard = 0
        while (!t.toInstant().isAfter(limit) && guard++ < 5000) {
            t = when (rule) {
                Recurrence.DAILY -> t.plusDays(1)
                Recurrence.WEEKLY -> t.plusWeeks(1)
                Recurrence.MONTHLY -> t.plusMonths(1)
                Recurrence.WEEKDAYS -> {
                    var n = t.plusDays(1)
                    while (n.dayOfWeek == DayOfWeek.SATURDAY || n.dayOfWeek == DayOfWeek.SUNDAY) n = n.plusDays(1)
                    n
                }
                Recurrence.NONE -> return null
            }
        }
        return t.toInstant().toEpochMilli()
    }

    fun isOverdue(triggerAt: Long, done: Boolean, now: Long) = !done && triggerAt < now
}
