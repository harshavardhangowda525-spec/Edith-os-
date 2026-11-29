#pragma once
// EDITH Display OS renderer: draws each screen into a Framebuffer.
// The Kotlin virtual device (android/.../oled/OledRenderer.kt) is a line-by-line port of this
// file; render parity is checked with framebuffer CRC32 values in protocol/render-vectors.json.
#include "display_models.h"
#include "font5x7.h"
#include "framebuffer.h"

namespace edith {

struct FontMetrics {
  uint8_t advance;  // pixels per character including spacing
  uint8_t glyphW;   // ink width of one glyph
  uint8_t glyphH;   // ink height
  uint8_t lineH;    // recommended line pitch
};
FontMetrics fontMetrics(Font f);
int textWidth(const char* s, Font f);
int fitChars(const char* s, Font f, int maxW);
// Characters per line for a given pixel width (used by the phone's word wrapper too).
int charsPerLine(Font f, int widthPx);

static const int TP_TEXT_X = 6;
static const int TP_TEXT_W = 122;
static const int TP_TOP = 12;
int tpVisibleRows(Font f);

class Renderer {
 public:
  explicit Renderer(Framebuffer& fb) : fb_(fb) {}

  // primitives
  int text(int x, int y, const char* s, Font f, bool on = true, int maxW = 0);
  void textCentered(int y, const char* s, Font f, bool on = true);
  void textRight(int rightX, int y, const char* s, Font f, bool on = true);
  void icon(int x, int y, Icon ic, bool on = true, int scale = 1);
  void statusBar(int iconIdx, const char* label, const char* right);
  void blocks(int x, int y, int count, int filled, int bw = 8, int bh = 3, int gap = 2);

  // screens
  void boot(const StatusInfo& st);
  void pairing(const PairingModel& m);
  void standby(const StatusInfo& st);
  void dashboard(const DashboardModel& m, const StatusInfo& st);
  void listening(const VoiceModel& v);
  void processing(const VoiceModel& v, uint32_t nowMs);
  void teleprompter(const TpView& tp);
  void notification(const NotificationModel& m, uint32_t remainingMs);
  void reminder(const ReminderModel& m, bool tpHeld, uint16_t tpLine);
  void meeting(const MeetingModel& m);
  void followups(const FollowupsModel& m);
  void ai(const AiModel& m);
  void diagnostics(const DiagModel& d);
  void disconnected(const StatusInfo& st, uint32_t nowMs);
  void sleep();
  void error(const ErrorModel& e);
  void textCard(const TextModel& t, const StatusInfo& st);

 private:
  void glyph(int x, int y, char c, Font f, bool on);
  Framebuffer& fb_;
};

int iconFromName(const char* name);  // -1 if unknown

}  // namespace edith
