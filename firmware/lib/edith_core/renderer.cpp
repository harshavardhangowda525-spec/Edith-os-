#include "renderer.h"

#include <stdio.h>
#include <string.h>

namespace edith {

static const char* const ICON_NAMES[] = {"signal", "mic", "bell", "cal", "check", "play", "spark", "link", "warn", "dot"};

int iconFromName(const char* name) {
  if (!name) return -1;
  for (int i = 0; i < (int)ICON_COUNT; ++i)
    if (strcmp(name, ICON_NAMES[i]) == 0) return i;
  return -1;
}

static const char* const SCREEN_NAMES[] = {"boot", "pairing", "standby", "dashboard", "listening", "processing",
                                           "teleprompter", "notification", "reminder", "meeting", "followups",
                                           "ai", "diagnostics", "disconnected", "sleep", "error", "text"};

const char* screenName(Screen s) {
  uint8_t i = (uint8_t)s;
  return i < SCREEN_COUNT ? SCREEN_NAMES[i] : "?";
}

bool screenFromName(const char* name, Screen& out) {
  if (!name) return false;
  for (uint8_t i = 0; i < SCREEN_COUNT; ++i)
    if (strcmp(name, SCREEN_NAMES[i]) == 0) {
      out = (Screen)i;
      return true;
    }
  return false;
}

bool fontFromName(const char* name, Font& out) {
  if (!name) return false;
  if (!strcmp(name, "small")) { out = Font::SMALL; return true; }
  if (!strcmp(name, "medium") || !strcmp(name, "bold")) { out = Font::BOLD; return true; }
  if (!strcmp(name, "large")) { out = Font::LARGE; return true; }
  return false;
}

FontMetrics fontMetrics(Font f) {
  switch (f) {
    case Font::BOLD: return FontMetrics{7, 6, 7, 10};
    case Font::LARGE: return FontMetrics{12, 10, 14, 16};
    case Font::DOT: return FontMetrics{18, 14, 20, 22};
    case Font::SMALL:
    default: return FontMetrics{6, 5, 7, 9};
  }
}

int textWidth(const char* s, Font f) {
  int n = s ? (int)strlen(s) : 0;
  if (n == 0) return 0;
  FontMetrics m = fontMetrics(f);
  return n * m.advance - (m.advance - m.glyphW);
}

int charsPerLine(Font f, int widthPx) {
  FontMetrics m = fontMetrics(f);
  int n = (widthPx + (m.advance - m.glyphW)) / m.advance;
  return n < 0 ? 0 : n;
}

int fitChars(const char* s, Font f, int maxW) {
  int n = s ? (int)strlen(s) : 0;
  int cap = charsPerLine(f, maxW);
  return n < cap ? n : cap;
}

int tpVisibleRows(Font f) {
  if (f == Font::DOT) f = Font::LARGE;
  int rows = (Framebuffer::H - TP_TOP) / fontMetrics(f).lineH;
  return rows > 5 ? 5 : rows;
}

void Renderer::glyph(int x, int y, char c, Font f, bool on) {
  unsigned char uc = (unsigned char)c;
  if (uc < 0x20 || uc > 0x7E) uc = '?';
  int idx = (uc - 0x20) * 5;
  for (int col = 0; col < 5; ++col) {
    uint8_t bits = FONT5X7[idx + col];
    for (int row = 0; row < 7; ++row) {
      if (!((bits >> row) & 1)) continue;
      switch (f) {
        case Font::SMALL: fb_.setPixel(x + col, y + row, on); break;
        case Font::BOLD:
          fb_.setPixel(x + col, y + row, on);
          fb_.setPixel(x + col + 1, y + row, on);
          break;
        case Font::LARGE: fb_.fillRect(x + col * 2, y + row * 2, 2, 2, on); break;
        case Font::DOT: fb_.fillRect(x + col * 3, y + row * 3, 2, 2, on); break;
      }
    }
  }
}

int Renderer::text(int x, int y, const char* s, Font f, bool on, int maxW) {
  if (!s) return 0;
  int n = (int)strlen(s);
  if (maxW > 0) n = fitChars(s, f, maxW);
  FontMetrics m = fontMetrics(f);
  for (int i = 0; i < n; ++i) glyph(x + i * m.advance, y, s[i], f, on);
  return n == 0 ? 0 : n * m.advance - (m.advance - m.glyphW);
}

void Renderer::textCentered(int y, const char* s, Font f, bool on) {
  int n = fitChars(s, f, Framebuffer::W);
  char buf[32];
  copyStr(buf, s, (size_t)(n + 1) < sizeof(buf) ? (size_t)(n + 1) : sizeof(buf));
  int w = textWidth(buf, f);
  text((Framebuffer::W - w) / 2, y, buf, f, on);
}

void Renderer::textRight(int rightX, int y, const char* s, Font f, bool on) {
  int w = textWidth(s, f);
  text(rightX + 1 - w, y, s, f, on);
}

void Renderer::icon(int x, int y, Icon ic, bool on, int scale) {
  uint8_t i = (uint8_t)ic;
  if (i >= ICON_COUNT) return;
  for (int col = 0; col < 7; ++col)
    for (int row = 0; row < 7; ++row)
      if ((ICONS7[i][col] >> row) & 1) fb_.fillRect(x + col * scale, y + row * scale, scale, scale, on);
}

void Renderer::statusBar(int iconIdx, const char* label, const char* right) {
  int x = 0;
  if (iconIdx >= 0) {
    icon(0, 0, (Icon)iconIdx);
    x = 9;
  } else if (iconIdx == -2) {  // pause glyph
    fb_.fillRect(0, 0, 2, 7);
    fb_.fillRect(4, 0, 2, 7);
    x = 9;
  }
  int rightW = right ? textWidth(right, Font::SMALL) : 0;
  text(x, 0, label, Font::SMALL, true, Framebuffer::W - x - (rightW ? rightW + 4 : 0));
  if (right) textRight(Framebuffer::W - 1, 0, right, Font::SMALL);
  fb_.dottedHline(0, 9, Framebuffer::W);
}

void Renderer::blocks(int x, int y, int count, int filled, int bw, int bh, int gap) {
  for (int i = 0; i < count; ++i) {
    int bx = x + i * (bw + gap);
    if (i < filled) fb_.fillRect(bx, y, bw, bh);
    else fb_.rect(bx, y, bw, bh);
  }
}

// ---------------------------------------------------------------- screens

void Renderer::boot(const StatusInfo& st) {
  textCentered(6, "EDITH", Font::DOT);
  blocks(15, 34, 10, st.bootProgress / 10);
  char buf[24];
  snprintf(buf, sizeof(buf), "OS %s", st.fw);
  textCentered(46, buf, Font::SMALL);
}

void Renderer::pairing(const PairingModel& m) {
  char secs[8];
  snprintf(secs, sizeof(secs), "%uS", (unsigned)m.secondsLeft);
  statusBar((int)Icon::SIGNAL, "PAIR", secs);
  textCentered(14, "ENTER CODE IN APP", Font::SMALL);
  char code[8];
  copyStr(code, m.code, sizeof(code));
  char shown[9];
  if (strlen(code) == 6) snprintf(shown, sizeof(shown), "%.3s %.3s", code, code + 3);
  else copyStr(shown, code, sizeof(shown));
  textCentered(26, shown, Font::LARGE);
  textCentered(48, m.id, Font::SMALL);
}

void Renderer::standby(const StatusInfo& st) {
  textCentered(0, st.date, Font::SMALL);
  textCentered(14, st.time, Font::DOT);
  icon(24, 50, Icon::BELL);
  char n[6];
  snprintf(n, sizeof(n), "%u", (unsigned)st.alerts);
  text(33, 50, n, Font::SMALL);
  if (st.nextMeeting[0]) {
    icon(64, 50, Icon::CAL);
    text(73, 50, st.nextMeeting, Font::SMALL);
  }
  if (st.muted) icon(120, 50, Icon::MIC);
}

void Renderer::dashboard(const DashboardModel& m, const StatusInfo& st) {
  statusBar((int)Icon::SIGNAL, "HOME", st.time);
  if (m.tileCount == 0) {
    textCentered(28, "NO DATA", Font::BOLD);
  } else {
    int n = m.tileCount > 3 ? 3 : m.tileCount;
    int tileW = (Framebuffer::W - (n - 1) * 3) / n;
    for (int i = 0; i < n; ++i) {
      const Tile& t = m.tiles[i];
      int tx = i * (tileW + 3);
      int inner = tileW - 6;
      fb_.rect(tx, 12, tileW, 40);
      int ic = iconFromName(t.icon);
      if (ic >= 0) icon(tx + 3, 15, (Icon)ic);
      if (textWidth(t.value, Font::LARGE) <= inner) text(tx + 3, 25, t.value, Font::LARGE);
      else text(tx + 3, 28, t.value, Font::BOLD, true, inner);
      text(tx + 3, 43, t.label, Font::SMALL, true, inner);
    }
  }
  text(0, 55, m.footer, Font::SMALL, true, Framebuffer::W);
}

void Renderer::listening(const VoiceModel& v) {
  fb_.circle(17, 31, 15);
  fb_.circle(17, 31, 11);
  icon(10, 24, Icon::MIC, true, 2);
  text(38, 12, "LISTENING", Font::BOLD);
  text(38, 26, v.text, Font::SMALL, true, 90);
  for (int i = 0; i < 9; ++i) {
    int h = v.levels[i] > 12 ? 12 : v.levels[i];
    if (h < 1) h = 1;
    fb_.fillRect(38 + i * 4, 52 - h, 3, h);
  }
}

void Renderer::processing(const VoiceModel& v, uint32_t nowMs) {
  statusBar((int)Icon::SPARK, "THINK", nullptr);
  int n = fitChars(v.text, Font::SMALL, Framebuffer::W);
  char line[LINE_CAP];
  copyStr(line, v.text, (size_t)n + 1 < sizeof(line) ? (size_t)n + 1 : sizeof(line));
  text(0, 14, line, Font::SMALL);
  const char* rest = v.text + n;
  while (*rest == ' ') rest++;
  text(0, 24, rest, Font::SMALL, true, Framebuffer::W);
  int k = (int)((nowMs / 300) % 4);
  blocks(0, 40, 4, k + 1, 8, 5, 2);
  text(46, 39, "PROCESSING", Font::SMALL);
}

void Renderer::teleprompter(const TpView& tp) {
  char right[12];
  right[0] = 0;
  if (tp.total) snprintf(right, sizeof(right), "%u/%u", (unsigned)(tp.line + 1), (unsigned)tp.total);
  statusBar(tp.playing ? (int)Icon::PLAY : -2, tp.label, right);
  int railH = Framebuffer::H - TP_TOP;
  fb_.dottedVline(0, TP_TOP, railH);
  if (tp.total) fb_.vline(0, TP_TOP, (int)((uint32_t)(tp.line + 1) * (uint32_t)railH / tp.total));
  Font f = tp.font == Font::DOT ? Font::LARGE : tp.font;
  FontMetrics m = fontMetrics(f);
  for (int r = 0; r < tp.rowCount; ++r) {
    int y = TP_TOP + r * m.lineH;
    if (tp.rows[r]) text(TP_TEXT_X, y, tp.rows[r], f, true, TP_TEXT_W);
    else if (r == tp.focusRow) text(TP_TEXT_X, y, "...", Font::SMALL);
    if (r == tp.focusRow) {
      int my = y + m.glyphH / 2 - 2;
      fb_.vline(2, my, 5);
      fb_.vline(3, my + 1, 3);
      fb_.setPixel(4, my + 2);
    }
  }
}

void Renderer::notification(const NotificationModel& m, uint32_t remainingMs) {
  fb_.rect(0, 4, Framebuffer::W, 56);
  int chipW = textWidth(m.app, Font::SMALL) + 4;
  fb_.fillRect(3, 7, chipW, 9);
  text(5, 8, m.app, Font::SMALL, false);
  int tx = 3 + chipW + 4;
  text(tx, 8, m.title, Font::SMALL, true, Framebuffer::W - tx - 3);
  for (int i = 0; i < m.lineCount && i < 3; ++i) text(4, 20 + i * 9, m.lines[i], Font::SMALL, true, 120);
  fb_.dottedHline(4, 54, 120);
  if (m.durMs) {
    uint32_t rem = remainingMs > m.durMs ? m.durMs : remainingMs;
    fb_.hline(4, 54, (int)(rem * 120u / m.durMs));
  }
}

void Renderer::reminder(const ReminderModel& m, bool tpHeld, uint16_t tpLine) {
  fb_.fillRect(0, 0, Framebuffer::W, 11);
  icon(2, 2, Icon::BELL, false);
  text(12, 2, "REMINDER", Font::SMALL, false);
  textRight(125, 2, m.time, Font::SMALL, false);
  int y0;
  if (textWidth(m.title, Font::LARGE) <= Framebuffer::W) {
    text(0, 15, m.title, Font::LARGE);
    y0 = 32;
  } else {
    text(0, 16, m.title, Font::BOLD, true, Framebuffer::W);
    y0 = 28;
  }
  for (int i = 0; i < m.lineCount && i < 2; ++i) text(0, y0 + i * 9, m.lines[i], Font::SMALL, true, Framebuffer::W);
  char foot[LINE_CAP];
  if (tpHeld) snprintf(foot, sizeof(foot), "HELD @%u > CONTINUE", (unsigned)(tpLine + 1));
  else copyStr(foot, "SAY DISMISS", sizeof(foot));
  text(0, 56, foot, Font::SMALL, true, Framebuffer::W);
}

void Renderer::meeting(const MeetingModel& m) {
  statusBar((int)Icon::CAL, "NEXT", m.in);
  text(0, 13, m.time, Font::DOT, true, Framebuffer::W);
  text(0, 37, m.title, Font::SMALL, true, Framebuffer::W);
  text(0, 46, m.sub, Font::SMALL, true, Framebuffer::W);
  fb_.dottedHline(0, 58, Framebuffer::W);
  int p = m.progress > 100 ? 100 : m.progress;
  int px = p * 124 / 100;
  fb_.hline(0, 58, px);
  fb_.fillRect(px, 56, 3, 5);
}

void Renderer::followups(const FollowupsModel& m) {
  statusBar((int)Icon::CHECK, "CLIENTS", nullptr);
  int due = 0;
  for (int i = 0; i < m.count && i < 3; ++i)
    if (!m.items[i].done) due++;
  char chip[10];
  snprintf(chip, sizeof(chip), "%d DUE", due);
  int w = textWidth(chip, Font::SMALL) + 4;
  fb_.fillRect(Framebuffer::W - w, 0, w, 9);
  text(Framebuffer::W - w + 2, 1, chip, Font::SMALL, false);
  if (m.count == 0) {
    textCentered(28, "ALL CLEAR", Font::BOLD);
    return;
  }
  for (int i = 0; i < m.count && i < 3; ++i) {
    const FollowupItem& it = m.items[i];
    int y = 13 + i * 11;
    if (it.done) fb_.fillRect(0, y, 7, 7);
    else fb_.rect(0, y, 7, 7);
    int w2 = text(10, y, it.text, Font::SMALL, true, it.urgent ? 108 : 118);
    if (it.done) fb_.hline(10, y + 3, w2);
    if (it.urgent) text(122, y, "!", Font::SMALL);
  }
}

void Renderer::ai(const AiModel& m) {
  char right[8];
  right[0] = 0;
  if (m.pageCount) snprintf(right, sizeof(right), "%u/%u", (unsigned)(m.page + 1), (unsigned)m.pageCount);
  statusBar((int)Icon::SPARK, "EDITH AI", right);
  if (m.pageCount == 0) return;
  uint8_t p = m.page < m.pageCount ? m.page : 0;
  for (int i = 0; i < 3; ++i) text(0, 13 + i * 10, m.pages[p][i], Font::SMALL, true, Framebuffer::W);
  int x = 0;
  for (int i = 0; i < m.pageCount; ++i) {
    int w = (i == p) ? 6 : 2;
    fb_.fillRect(x, 50, w, 3);
    x += w + 2;
  }
}

static int clampi(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

void Renderer::diagnostics(const DiagModel& d) {
  char right[12];
  if (d.oledOk) snprintf(right, sizeof(right), "0X%02X OK", (unsigned)d.i2cAddr);
  else copyStr(right, "OLED ?", sizeof(right));
  statusBar(-1, "DIAG", right);
  char v[12];
  // MIC
  text(0, 12, "MIC", Font::SMALL);
  blocks(28, 13, 8, d.micOk ? clampi(d.micPeakDb + 60, 0, 60) * 8 / 60 : 0, 6, 5, 1);
  if (d.micOk) snprintf(v, sizeof(v), "%d", (int)d.micPeakDb); else copyStr(v, "N/A", sizeof(v));
  textRight(127, 12, v, Font::SMALL);
  // RSSI
  text(0, 22, "RSSI", Font::SMALL);
  bool hasRssi = d.bleConnected && d.rssi != 0;
  blocks(28, 23, 8, hasRssi ? clampi(d.rssi + 100, 0, 70) * 8 / 70 : 0, 6, 5, 1);
  if (hasRssi) snprintf(v, sizeof(v), "%d", (int)d.rssi); else copyStr(v, "--", sizeof(v));
  textRight(127, 22, v, Font::SMALL);
  // HEAP
  text(0, 32, "HEAP", Font::SMALL);
  blocks(28, 33, 8, d.totalHeap ? (int)((uint64_t)d.freeHeap * 8 / d.totalHeap) : 0, 6, 5, 1);
  snprintf(v, sizeof(v), "%luK", (unsigned long)(d.freeHeap / 1024));
  textRight(127, 32, v, Font::SMALL);
  // UPTIME
  text(0, 44, "UP", Font::SMALL);
  snprintf(v, sizeof(v), "%02lu:%02lu", (unsigned long)(d.uptimeS / 3600), (unsigned long)((d.uptimeS / 60) % 60));
  textRight(127, 44, v, Font::SMALL);
  text(0, 55, d.micOk ? "MIC OK" : "MIC NOT FOUND", Font::SMALL);
}

void Renderer::disconnected(const StatusInfo& st, uint32_t nowMs) {
  (void)st;
  icon(57, 4, Icon::LINK, true, 2);
  textCentered(22, "LINK LOST", Font::LARGE);
  blocks(40, 42, 5, (int)((nowMs / 400) % 6));
  textCentered(50, "WAITING FOR PHONE", Font::SMALL);
}

void Renderer::sleep() { fb_.setPixel(126, 62); }

void Renderer::error(const ErrorModel& e) {
  fb_.fillRect(0, 0, Framebuffer::W, 11);
  icon(2, 2, Icon::WARN, false);
  char buf[LINE_CAP];
  snprintf(buf, sizeof(buf), "E%02u %s", (unsigned)e.code, e.title);
  text(12, 2, buf, Font::SMALL, false, 112);
  for (int i = 0; i < e.lineCount && i < 3; ++i) text(0, 15 + i * 9, e.lines[i], Font::SMALL, true, Framebuffer::W);
  text(0, 55, "SAY \"DIAGNOSE\"", Font::SMALL);
}

void Renderer::textCard(const TextModel& t, const StatusInfo& st) {
  statusBar(-1, t.title, st.time);
  for (int i = 0; i < t.lineCount && i < 5; ++i) text(0, 13 + i * 10, t.lines[i], Font::SMALL, true, Framebuffer::W);
}

}  // namespace edith
