#pragma once
// Display/interaction state machine shared by the ESP32 firmware and (as a Kotlin port) the
// Android virtual device. Time is injected (nowMs) so it is deterministic and unit-testable.
#include "display_models.h"
#include "framebuffer.h"

namespace edith {

enum class Overlay : uint8_t { NONE = 0, NOTIFICATION = 1, VOICE = 2, REMINDER = 3 };
enum class TpAction : uint8_t { PLAY, PAUSE, NEXT, PREV, RESTART, SPEED, STOP };
bool tpActionFromName(const char* name, TpAction& out);

struct DisplayConfig {
  uint8_t brightness = 180;  // SSD1306 contrast register 0..255
  uint8_t contrast = 1;      // 0 low, 1 normal, 2 high (mapped to VCOMH level)
  bool flipH = false;
  bool flipV = false;
  uint16_t rotation = 0;      // 0 or 180 (90/270 not supported on 128x64 in V1)
  uint32_t notifDurMs = 5000;
  uint16_t timeoutS = 30;     // inactivity -> standby; 0 = never
};

class Teleprompter {
 public:
  static const uint8_t BUF = 48;
  void init(const char* id, uint16_t total, Font font, uint32_t intervalMs, uint32_t now);
  void chunk(const char* id, uint16_t start, const char* const* lines, uint8_t count);
  void play(uint32_t now) { if (active_ && total_) { playing_ = true; last_ = now; } }
  void pause() { playing_ = false; }
  void next();
  void prev();
  void restart(uint32_t now) { line_ = 0; last_ = now; dirty_ = true; }
  void stop() { active_ = false; playing_ = false; dirty_ = true; }
  void setInterval(uint32_t ms) { if (ms >= 300 && ms <= 60000) interval_ = ms; }
  void tick(uint32_t now);
  const char* lineAt(uint16_t idx) const;
  // First missing line index the device needs soon, or -1.
  int need() const;
  void view(TpView& v) const;

  bool active() const { return active_; }
  bool playing() const { return playing_; }
  uint16_t line() const { return line_; }
  uint16_t total() const { return total_; }
  uint32_t interval() const { return interval_; }
  const char* id() const { return id_; }
  Font font() const { return font_; }
  bool takeDirty() { bool d = dirty_; dirty_ = false; return d; }

 private:
  bool active_ = false, playing_ = false, dirty_ = false;
  char id_[16] = {0};
  uint16_t total_ = 0, line_ = 0;
  Font font_ = Font::SMALL;
  uint32_t interval_ = 2200, last_ = 0;
  int32_t abs_[BUF];
  char lines_[BUF][LINE_CAP];
};

class DeviceState {
 public:
  DeviceState();
  void begin(uint32_t now);  // shows boot screen
  void tick(uint32_t now);

  // link events
  void onPairing(const char* code, const char* id, uint16_t seconds);
  void onConnected(uint32_t now);
  void onDisconnected(uint32_t now);
  bool connected() const { return connected_; }

  // base screens
  void showBase(Screen s, uint32_t now);
  Screen base() const { return base_; }
  Screen visible() const;
  Overlay overlay() const { return overlay_; }

  // overlays
  void showNotification(const NotificationModel& m, uint32_t now);
  void showReminder(const ReminderModel& m, uint32_t now);
  void dismissOverlay(uint32_t now);
  void setVoice(VoiceState s, const char* text, uint32_t now);
  void pushMicLevel(uint8_t level);
  void tpControl(TpAction a, uint32_t intervalMs, uint32_t now);
  bool tpHeld() const { return tpHeldByReminder_; }

  // system
  void sleep(uint32_t now);
  void wake(uint32_t now);
  bool asleep() const { return base_ == Screen::SLEEP; }
  void touch(uint32_t now) { lastActivity_ = now; }

  void render(Framebuffer& fb, uint32_t now) const;

  // models (written by the command handler, then showBase()/show*() is called)
  StatusInfo status;
  DashboardModel dashboard;
  MeetingModel meeting;
  FollowupsModel followups;
  AiModel ai;
  TextModel text;
  DiagModel diag;
  ErrorModel error;
  PairingModel pairing;
  VoiceModel voice;
  NotificationModel notification;
  ReminderModel reminder;
  Teleprompter tp;
  DisplayConfig config;

 private:
  void endOverlay(uint32_t now);
  Screen base_, beforeSleep_, beforeDisconnect_;
  Overlay overlay_;
  uint32_t overlayStart_, overlayDur_, lastActivity_, disconnectedAt_, bootStart_;
  bool connected_, tpWasPlaying_, tpHeldByReminder_, disconnectPending_;
  // queued overlays (one pending notification and one pending reminder)
  bool queuedNotif_, queuedRem_;
  NotificationModel qNotif_;
  ReminderModel qRem_;
};

}  // namespace edith
