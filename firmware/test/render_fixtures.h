#pragma once
// Render fixtures shared by the native unit tests and tools/render_vectors.cpp.
// android/app/src/test/.../RenderParityTest.kt builds the SAME fixtures and must produce
// identical framebuffer CRC32 values (protocol/render-vectors.json).
#include "device_state.h"

namespace fixtures {
using namespace edith;

static const char* const SCRIPT[] = {
    "Hi, I'm from Infinity", "Web & Apps. Today I", "want to show you",
    "everything you need", "to book clients from", "your phone, in one",
    "dashboard. Let me", "start with the", "enquiry inbox, where", "every lead lands",
    "automatically. Next,", "the proposal builder", "turns a call into a", "priced quote in",
    "minutes. Finally,", "follow-ups remind"};

inline void baseStatus(DeviceState& s) {
  copyStr(s.status.time, "18:42", sizeof(s.status.time));
  copyStr(s.status.date, "SAT 29 NOV", sizeof(s.status.date));
  s.status.alerts = 3;
  copyStr(s.status.nextMeeting, "16:30", sizeof(s.status.nextMeeting));
}

inline void tile(Tile& t, const char* icon, const char* value, const char* label) {
  copyStr(t.icon, icon, sizeof(t.icon));
  copyStr(t.value, value, sizeof(t.value));
  copyStr(t.label, label, sizeof(t.label));
}

inline void teleprompterAt13(DeviceState& s, uint32_t& now) {
  s.onConnected(0);
  s.tp.init("s1", 38, Font::SMALL, 2200, 0);
  s.tp.chunk("s1", 0, SCRIPT, 16);
  s.tpControl(TpAction::PLAY, 0, 0);
  for (uint32_t i = 1; i <= 13; ++i) s.tick(i * 2200);
  now = 13 * 2200;
}

static const int COUNT = 17;
static const char* const NAMES[COUNT] = {"boot", "pairing", "standby", "dashboard", "listening", "processing",
                                         "teleprompter", "notification", "reminder_over_teleprompter", "meeting",
                                         "followups", "ai", "diagnostics", "disconnected", "sleep", "error", "text"};

// Builds fixture i into s and returns the time to render at.
inline uint32_t build(int i, DeviceState& s) {
  uint32_t now = 0;
  baseStatus(s);
  switch (i) {
    case 0: s.begin(0); s.tick(900); now = 900; break;
    case 1: s.onPairing("482913", "EDITH-3F2A", 118); break;
    case 2: s.onConnected(0); s.showBase(Screen::STANDBY, 0); break;
    case 3:
      s.onConnected(0);
      s.dashboard.tileCount = 3;
      tile(s.dashboard.tiles[0], "cal", "16:30", "MEET");
      tile(s.dashboard.tiles[1], "bell", "3", "ALERTS");
      tile(s.dashboard.tiles[2], "check", "2", "TASKS");
      copyStr(s.dashboard.footer, "NEXT: WEBSITE DEMO", LINE_CAP);
      s.showBase(Screen::DASHBOARD, 0);
      break;
    case 4: {
      s.onConnected(0);
      const uint8_t lv[9] = {2, 5, 9, 4, 8, 3, 6, 1, 0};
      for (int k = 0; k < 9; ++k) s.pushMicLevel(lv[k]);
      s.setVoice(VoiceState::LISTENING, "remind me at", 0);
      break;
    }
    case 5:
      s.onConnected(0);
      s.setVoice(VoiceState::PROCESSING, "remind me at six pm to call the new client", 0);
      now = 650;
      break;
    case 6: teleprompterAt13(s, now); break;
    case 7: {
      s.onConnected(0);
      s.showBase(Screen::DASHBOARD, 0);
      NotificationModel n;
      memset(&n, 0, sizeof(n));
      copyStr(n.app, "WA", sizeof(n.app));
      copyStr(n.title, "WHATSAPP - 3", LINE_CAP);
      n.lineCount = 2;
      copyStr(n.lines[0], "From: hidden", LINE_CAP);
      copyStr(n.lines[1], "Read on your phone", LINE_CAP);
      n.durMs = 5000;
      n.pri = 1;
      s.showNotification(n, 0);
      now = 1900;
      break;
    }
    case 8: {
      teleprompterAt13(s, now);
      ReminderModel r;
      memset(&r, 0, sizeof(r));
      copyStr(r.id, "r1", sizeof(r.id));
      copyStr(r.title, "CALL CLIENT", LINE_CAP);
      copyStr(r.time, "18:00", sizeof(r.time));
      r.lineCount = 1;
      copyStr(r.lines[0], "Proposal follow-up", LINE_CAP);
      r.pri = 2;
      s.showReminder(r, now);
      break;
    }
    case 9:
      s.onConnected(0);
      copyStr(s.meeting.time, "16:30", sizeof(s.meeting.time));
      copyStr(s.meeting.in, "IN 2H10", sizeof(s.meeting.in));
      copyStr(s.meeting.title, "Website demo", LINE_CAP);
      copyStr(s.meeting.sub, "Google Meet - 30 min", LINE_CAP);
      s.meeting.progress = 64;
      s.showBase(Screen::MEETING, 0);
      break;
    case 10:
      s.onConnected(0);
      s.followups.count = 3;
      copyStr(s.followups.items[0].text, "Proposal revision", LINE_CAP);
      s.followups.items[0].urgent = true;
      copyStr(s.followups.items[1].text, "Quote reply", LINE_CAP);
      copyStr(s.followups.items[2].text, "Logo feedback", LINE_CAP);
      s.followups.items[2].done = true;
      s.showBase(Screen::FOLLOWUPS, 0);
      break;
    case 11:
      s.onConnected(0);
      s.ai.pageCount = 2;
      copyStr(s.ai.pages[0][0], "Best slot for the", LINE_CAP);
      copyStr(s.ai.pages[0][1], "follow-up call is", LINE_CAP);
      copyStr(s.ai.pages[0][2], "11:00 tomorrow.", LINE_CAP);
      copyStr(s.ai.pages[1][0], "Second page.", LINE_CAP);
      s.showBase(Screen::AI, 0);
      break;
    case 12:
      s.onConnected(0);
      s.diag.oledOk = true;
      s.diag.i2cAddr = 0x3C;
      s.diag.micOk = true;
      s.diag.micPeakDb = -18;
      s.diag.bleConnected = true;
      s.diag.rssi = -58;
      s.diag.freeHeap = 182000;
      s.diag.totalHeap = 300000;
      s.diag.uptimeS = 8040;
      s.showBase(Screen::DIAGNOSTICS, 0);
      break;
    case 13:
      s.onConnected(0);
      s.showBase(Screen::DASHBOARD, 0);
      s.onDisconnected(1000);
      s.tick(3100);
      now = 3200;
      break;
    case 14: s.onConnected(0); s.sleep(0); break;
    case 15:
      s.onConnected(0);
      s.error.code = 12;
      copyStr(s.error.title, "MIC", sizeof(s.error.title));
      s.error.lineCount = 2;
      copyStr(s.error.lines[0], "INMP441 not found", LINE_CAP);
      copyStr(s.error.lines[1], "SCK26 WS25 SD33", LINE_CAP);
      s.showBase(Screen::ERROR, 0);
      break;
    case 16:
      s.onConnected(0);
      copyStr(s.text.title, "EDITH", LINE_CAP);
      s.text.lineCount = 2;
      copyStr(s.text.lines[0], "Hello from EDITH", LINE_CAP);
      copyStr(s.text.lines[1], "Second line", LINE_CAP);
      s.showBase(Screen::TEXT, 0);
      break;
  }
  return now;
}
}  // namespace fixtures
