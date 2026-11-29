package com.infinitywebapps.edith

import com.infinitywebapps.edith.Vectors.toHex
import com.infinitywebapps.edith.oled.AiModel
import com.infinitywebapps.edith.oled.DashboardModel
import com.infinitywebapps.edith.oled.DeviceState
import com.infinitywebapps.edith.oled.DiagModel
import com.infinitywebapps.edith.oled.ErrorModel
import com.infinitywebapps.edith.oled.FollowupItem
import com.infinitywebapps.edith.oled.FollowupsModel
import com.infinitywebapps.edith.oled.Framebuffer
import com.infinitywebapps.edith.oled.MeetingModel
import com.infinitywebapps.edith.oled.NotificationModel
import com.infinitywebapps.edith.oled.OledFont
import com.infinitywebapps.edith.oled.ReminderModel
import com.infinitywebapps.edith.oled.Screen
import com.infinitywebapps.edith.oled.TextModel
import com.infinitywebapps.edith.oled.Tile
import com.infinitywebapps.edith.oled.TpAction
import com.infinitywebapps.edith.oled.VoiceState
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test

/** Builds the same fixtures as firmware/test/render_fixtures.h and requires identical framebuffers. */
class RenderParityTest {
    private val script = listOf(
        "Hi, I'm from Infinity", "Web & Apps. Today I", "want to show you", "everything you need", "to book clients from",
        "your phone, in one", "dashboard. Let me", "start with the", "enquiry inbox, where", "every lead lands",
        "automatically. Next,", "the proposal builder", "turns a call into a", "priced quote in", "minutes. Finally,", "follow-ups remind",
    )

    private fun base(s: DeviceState) {
        s.status.time = "18:42"; s.status.date = "SAT 29 NOV"; s.status.alerts = 3; s.status.nextMeeting = "16:30"
    }

    private fun tpAt13(s: DeviceState): Long {
        s.onConnected(0)
        s.tp.init("s1", 38, OledFont.SMALL, 2200, 0)
        s.tp.chunk("s1", 0, script)
        s.tpControl(TpAction.PLAY, 0, 0)
        for (i in 1..13) s.tick(i * 2200L)
        return 13 * 2200L
    }

    private fun build(name: String, s: DeviceState): Long {
        base(s)
        var now = 0L
        when (name) {
            "boot" -> { s.begin(0); s.tick(900); now = 900 }
            "pairing" -> s.onPairing("482913", "EDITH-3F2A", 118)
            "standby" -> { s.onConnected(0); s.showBase(Screen.STANDBY, 0) }
            "dashboard" -> {
                s.onConnected(0)
                s.dashboard = DashboardModel(listOf(Tile("cal", "16:30", "MEET"), Tile("bell", "3", "ALERTS"), Tile("check", "2", "TASKS")), "NEXT: WEBSITE DEMO")
                s.showBase(Screen.DASHBOARD, 0)
            }
            "listening" -> {
                s.onConnected(0)
                listOf(2, 5, 9, 4, 8, 3, 6, 1, 0).forEach { s.pushMicLevel(it) }
                s.setVoice(VoiceState.LISTENING, "remind me at", 0)
            }
            "processing" -> { s.onConnected(0); s.setVoice(VoiceState.PROCESSING, "remind me at six pm to call the new client", 0); now = 650 }
            "teleprompter" -> now = tpAt13(s)
            "notification" -> {
                s.onConnected(0); s.showBase(Screen.DASHBOARD, 0)
                s.showNotification(NotificationModel("WA", "WHATSAPP - 3", listOf("From: hidden", "Read on your phone"), 5000, 1), 0)
                now = 1900
            }
            "reminder_over_teleprompter" -> {
                now = tpAt13(s)
                s.showReminder(ReminderModel("r1", "CALL CLIENT", "18:00", listOf("Proposal follow-up"), 2, 0), now)
            }
            "meeting" -> { s.onConnected(0); s.meeting = MeetingModel("16:30", "IN 2H10", "Website demo", "Google Meet - 30 min", 64); s.showBase(Screen.MEETING, 0) }
            "followups" -> {
                s.onConnected(0)
                s.followups = FollowupsModel(listOf(FollowupItem("Proposal revision", urgent = true), FollowupItem("Quote reply"), FollowupItem("Logo feedback", done = true)))
                s.showBase(Screen.FOLLOWUPS, 0)
            }
            "ai" -> {
                s.onConnected(0)
                s.ai = AiModel(listOf(listOf("Best slot for the", "follow-up call is", "11:00 tomorrow."), listOf("Second page.", "", "")))
                s.showBase(Screen.AI, 0)
            }
            "diagnostics" -> {
                s.onConnected(0)
                s.diag = DiagModel(true, 0x3C, true, -18, true, -58, 182000, 300000, 8040)
                s.showBase(Screen.DIAGNOSTICS, 0)
            }
            "disconnected" -> { s.onConnected(0); s.showBase(Screen.DASHBOARD, 0); s.onDisconnected(1000); s.tick(3100); now = 3200 }
            "sleep" -> { s.onConnected(0); s.sleep(0) }
            "error" -> { s.onConnected(0); s.error = ErrorModel(12, "MIC", listOf("INMP441 not found", "SCK26 WS25 SD33")); s.showBase(Screen.ERROR, 0) }
            "text" -> { s.onConnected(0); s.text = TextModel("EDITH", listOf("Hello from EDITH", "Second line")); s.showBase(Screen.TEXT, 0) }
            else -> error("unknown fixture $name")
        }
        return now
    }

    @Test fun everyScreenMatchesFirmwareRenderer() {
        val fixtures = Vectors.load("render-vectors.json")["fixtures"]!!.jsonArray.map { it.jsonObject }
        assertEquals(17, fixtures.size)
        for (f in fixtures) {
            val name = f["name"]!!.jsonPrimitive.content
            val s = DeviceState()
            val now = build(name, s)
            val fb = Framebuffer()
            s.render(fb, now)
            assertEquals("framebuffer mismatch for $name", f["hex"]!!.jsonPrimitive.content, fb.buf.toHex())
            assertEquals(f["crc32"]!!.jsonPrimitive.long, fb.checksum())
        }
    }
}
