package com.infinitywebapps.edith

import com.infinitywebapps.edith.data.AppRuleEntity
import com.infinitywebapps.edith.data.Settings
import com.infinitywebapps.edith.data.TeleprompterNotifPolicy
import com.infinitywebapps.edith.notify.IncomingNotification
import com.infinitywebapps.edith.notify.NotificationFilter
import com.infinitywebapps.edith.notify.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class NotificationFilterTest {
    private val rules = NotificationFilter.DEFAULT_APPS.associateBy { it.pkg } + ("com.bank" to AppRuleEntity("com.bank", "Bank", false))
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 11, 29, h, m, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun wa(t: Long, text: String = "hello") = IncomingNotification("k$t$text", "com.whatsapp", "WhatsApp", "Ravi", text, t)
    private fun f() = NotificationFilter(ZoneOffset.UTC)

    @Test fun maskedByDefault() {
        val d = f().decide(wa(at(12)), rules, Settings(), false, true)
        assertEquals(Outcome.SENT, d.outcome)
        assertTrue(d.masked)
        assertEquals(listOf("Content hidden", "Read on your phone"), d.lines)
        assertEquals("WA", d.app)
    }

    @Test fun unmaskedShowsWrappedContent() {
        val d = f().decide(wa(at(12), "a long message ".repeat(10)), rules, Settings(maskSensitive = false), false, true)
        assertTrue(d.lines.size <= 3 && d.lines.all { it.length <= 20 })
    }

    @Test fun notAllowlistedIsBlocked() =
        assertEquals(Outcome.BLOCKED, f().decide(IncomingNotification("b", "com.bank", "Bank", "OTP", "123", at(12)), rules, Settings(), false, true).outcome)

    @Test fun unknownAppBlocked() =
        assertEquals(Outcome.BLOCKED, f().decide(IncomingNotification("u", "com.random", "R", "x", "y", at(12)), rules, Settings(), false, true).outcome)

    @Test fun duplicatesSuppressedWithinWindow() {
        val fl = f()
        assertEquals(Outcome.SENT, fl.decide(wa(at(12)), rules, Settings(), false, true).outcome)
        assertEquals(Outcome.DUPLICATE, fl.decide(wa(at(12) + 10_000).copy(key = "x"), rules, Settings(), false, true).outcome)
        assertEquals(Outcome.SENT, fl.decide(wa(at(12) + 120_000), rules, Settings(), false, true).outcome)
    }

    @Test fun groupedCountInTitle() {
        val fl = f()
        fl.decide(wa(at(12), "a"), rules, Settings(), false, true)
        fl.decide(wa(at(12) + 1000, "b"), rules, Settings(), false, true)
        val d = fl.decide(wa(at(12) + 2000, "c"), rules, Settings(), false, true)
        assertEquals("WHATSAPP - 3", d.title)
    }

    @Test fun quietHoursAcrossMidnightHoldNormalButNotUrgent() {
        val s = Settings(quietHoursEnabled = true, quietStartMin = 22 * 60, quietEndMin = 7 * 60)
        assertEquals(Outcome.QUIET_HOURS, f().decide(wa(at(23)), rules, s, false, true).outcome)
        assertEquals(Outcome.QUIET_HOURS, f().decide(wa(at(3)), rules, s, false, true).outcome)
        assertEquals(Outcome.SENT, f().decide(wa(at(8)), rules, s, false, true).outcome)
        val cal = IncomingNotification("c", "com.google.android.calendar", "Calendar", "Demo", "in 10 min", at(23))
        assertEquals(Outcome.SENT, f().decide(cal, rules, s, false, true).outcome) // calendar is urgent priority
    }

    @Test fun teleprompterPolicies() {
        assertEquals(Outcome.HELD, f().decide(wa(at(12)), rules, Settings(duringTeleprompter = TeleprompterNotifPolicy.URGENT_ONLY), true, true).outcome)
        assertEquals(Outcome.SENT, f().decide(wa(at(12)), rules, Settings(duringTeleprompter = TeleprompterNotifPolicy.SHOW_ALL), true, true).outcome)
        val cal = IncomingNotification("c", "com.google.android.calendar", "Calendar", "Demo", "now", at(12))
        assertEquals(Outcome.HELD, f().decide(cal, rules, Settings(duringTeleprompter = TeleprompterNotifPolicy.HOLD_ALL), true, true).outcome)
    }

    @Test fun ongoingIgnoredAndDisconnectedReported() {
        assertEquals(Outcome.IGNORED, f().decide(wa(at(12)).copy(isOngoing = true), rules, Settings(), false, true).outcome)
        assertEquals(Outcome.NOT_CONNECTED, f().decide(wa(at(12)), rules, Settings(), false, false).outcome)
        assertEquals(Outcome.BLOCKED, f().decide(wa(at(12)), rules, Settings(notificationsEnabled = false), false, true).outcome)
    }
}
