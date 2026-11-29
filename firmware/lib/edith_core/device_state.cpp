#include "device_state.h"

#include <stdio.h>
#include <string.h>

#include "renderer.h"

namespace edith {

// ------------------------------------------------------------ Teleprompter

void Teleprompter::init(const char* id, uint16_t total, Font font, uint32_t intervalMs, uint32_t now) {
  copyStr(id_, id, sizeof(id_));
  total_ = total;
  font_ = font == Font::DOT ? Font::LARGE : font;
  interval_ = intervalMs < 300 ? 300 : (intervalMs > 60000 ? 60000 : intervalMs);
  line_ = 0;
  playing_ = false;
  active_ = true;
  last_ = now;
  dirty_ = true;
  for (uint8_t i = 0; i < BUF; ++i) abs_[i] = -1;
}

void Teleprompter::chunk(const char* id, uint16_t start, const char* const* lines, uint8_t count) {
  if (!active_ || strcmp(id, id_) != 0) return;
  for (uint8_t j = 0; j < count; ++j) {
    uint32_t idx = (uint32_t)start + j;
    if (idx >= total_) break;
    uint8_t slot = (uint8_t)(idx % BUF);
    abs_[slot] = (int32_t)idx;
    copyStr(lines_[slot], lines[j], LINE_CAP);
  }
  dirty_ = true;
}

void Teleprompter::next() {
  if (active_ && line_ + 1 < total_) {
    line_++;
    dirty_ = true;
  }
}

void Teleprompter::prev() {
  if (active_ && line_ > 0) {
    line_--;
    dirty_ = true;
  }
}

void Teleprompter::tick(uint32_t now) {
  if (!playing_) return;
  if ((uint32_t)(now - last_) < interval_) return;
  last_ = now;
  if (line_ + 1 < total_) line_++;
  else playing_ = false;
  dirty_ = true;
}

const char* Teleprompter::lineAt(uint16_t idx) const {
  uint8_t slot = (uint8_t)(idx % BUF);
  return abs_[slot] == (int32_t)idx ? lines_[slot] : nullptr;
}

int Teleprompter::need() const {
  if (!active_ || total_ == 0) return -1;
  uint32_t lo = line_ > 0 ? line_ - 1u : 0u;
  uint32_t hi = (uint32_t)line_ + (uint32_t)tpVisibleRows(font_) + 12u;
  if (hi > total_) hi = total_;
  for (uint32_t i = lo; i < hi; ++i)
    if (!lineAt((uint16_t)i)) return (int)i;
  return -1;
}

void Teleprompter::view(TpView& v) const {
  v.font = font_;
  v.total = total_;
  v.line = line_;
  v.playing = playing_;
  snprintf(v.label, sizeof(v.label), "%u.%uS", (unsigned)((interval_ / 1000) % 100), (unsigned)((interval_ % 1000) / 100));
  int rows = tpVisibleRows(font_);
  v.rowCount = (uint8_t)rows;
  v.focusRow = (uint8_t)((line_ > 0 && rows >= 2) ? 1 : 0);
  int start = (int)line_ - (int)v.focusRow;
  for (int r = 0; r < rows; ++r) {
    int idx = start + r;
    if (idx >= (int)total_) v.rows[r] = "";
    else v.rows[r] = lineAt((uint16_t)idx);
  }
}

bool tpActionFromName(const char* n, TpAction& out) {
  if (!n) return false;
  static const char* const names[] = {"play", "pause", "next", "prev", "restart", "speed", "stop"};
  for (uint8_t i = 0; i < 7; ++i)
    if (strcmp(n, names[i]) == 0) {
      out = (TpAction)i;
      return true;
    }
  if (strcmp(n, "continue") == 0) { out = TpAction::PLAY; return true; }
  return false;
}

// ------------------------------------------------------------ DeviceState

DeviceState::DeviceState() {
  memset(&status, 0, sizeof(status));
  memset(&dashboard, 0, sizeof(dashboard));
  memset(&meeting, 0, sizeof(meeting));
  memset(&followups, 0, sizeof(followups));
  memset(&ai, 0, sizeof(ai));
  memset(&text, 0, sizeof(text));
  memset(&diag, 0, sizeof(diag));
  memset(&error, 0, sizeof(error));
  memset(&pairing, 0, sizeof(pairing));
  memset(&voice, 0, sizeof(voice));
  memset(&notification, 0, sizeof(notification));
  memset(&reminder, 0, sizeof(reminder));
  copyStr(status.time, "--:--", sizeof(status.time));
  copyStr(status.fw, "1.0.0", sizeof(status.fw));
  base_ = Screen::BOOT;
  beforeSleep_ = Screen::STANDBY;
  beforeDisconnect_ = Screen::STANDBY;
  overlay_ = Overlay::NONE;
  overlayStart_ = overlayDur_ = lastActivity_ = disconnectedAt_ = 0;
  connected_ = tpWasPlaying_ = tpHeldByReminder_ = disconnectPending_ = false;
  queuedNotif_ = queuedRem_ = false;
  bootStart_ = 0;
}

void DeviceState::begin(uint32_t now) {
  base_ = Screen::BOOT;
  bootStart_ = now;
  status.bootProgress = 0;
  lastActivity_ = now;
}

static bool isRestorable(Screen s) {
  return s != Screen::BOOT && s != Screen::PAIRING && s != Screen::DISCONNECTED && s != Screen::SLEEP &&
         s != Screen::NOTIFICATION && s != Screen::REMINDER && s != Screen::LISTENING && s != Screen::PROCESSING;
}

void DeviceState::tick(uint32_t now) {
  if (base_ == Screen::BOOT) {
    uint32_t p = (now - bootStart_) / 15;
    status.bootProgress = (uint8_t)(p > 100 ? 100 : p);
    if (p >= 100) base_ = connected_ ? Screen::STANDBY : Screen::DISCONNECTED;
  }
  if (base_ == Screen::TELEPROMPTER && overlay_ == Overlay::NONE) tp.tick(now);
  if ((overlay_ == Overlay::NOTIFICATION || overlay_ == Overlay::REMINDER) && overlayDur_ &&
      (uint32_t)(now - overlayStart_) >= overlayDur_)
    endOverlay(now);
  if (disconnectPending_ && (uint32_t)(now - disconnectedAt_) >= 2000) {
    disconnectPending_ = false;
    if (isRestorable(base_)) beforeDisconnect_ = base_;
    if (base_ != Screen::SLEEP && base_ != Screen::BOOT) base_ = Screen::DISCONNECTED;
    tp.pause();
  }
  if (config.timeoutS && connected_ && overlay_ == Overlay::NONE && isRestorable(base_) &&
      base_ != Screen::STANDBY && base_ != Screen::TELEPROMPTER &&
      (uint32_t)(now - lastActivity_) >= (uint32_t)config.timeoutS * 1000u)
    base_ = Screen::STANDBY;
}

void DeviceState::onPairing(const char* code, const char* id, uint16_t seconds) {
  copyStr(pairing.code, code, sizeof(pairing.code));
  copyStr(pairing.id, id, sizeof(pairing.id));
  pairing.secondsLeft = seconds;
  base_ = Screen::PAIRING;
}

void DeviceState::onConnected(uint32_t now) {
  connected_ = true;
  disconnectPending_ = false;
  if (base_ == Screen::DISCONNECTED || base_ == Screen::PAIRING) base_ = beforeDisconnect_;
  touch(now);
}

void DeviceState::onDisconnected(uint32_t now) {
  connected_ = false;
  disconnectPending_ = true;
  disconnectedAt_ = now;
  if (overlay_ == Overlay::VOICE) overlay_ = Overlay::NONE;
  voice.state = VoiceState::IDLE;
}

void DeviceState::showBase(Screen s, uint32_t now) {
  if (s == Screen::NOTIFICATION || s == Screen::REMINDER || s == Screen::LISTENING || s == Screen::PROCESSING)
    return;
  if (s == Screen::SLEEP) {
    sleep(now);
    return;
  }
  if (base_ == Screen::TELEPROMPTER && s != Screen::TELEPROMPTER) {
    tp.pause();
    tpWasPlaying_ = false;
  }
  base_ = s;
  touch(now);
}

Screen DeviceState::visible() const {
  if (base_ == Screen::SLEEP) return Screen::SLEEP;
  switch (overlay_) {
    case Overlay::REMINDER: return Screen::REMINDER;
    case Overlay::NOTIFICATION: return Screen::NOTIFICATION;
    case Overlay::VOICE: return voice.state == VoiceState::LISTENING ? Screen::LISTENING : Screen::PROCESSING;
    default: return base_;
  }
}

void DeviceState::showNotification(const NotificationModel& m, uint32_t now) {
  if (asleep() || overlay_ == Overlay::REMINDER || overlay_ == Overlay::VOICE) {
    qNotif_ = m;
    queuedNotif_ = true;
    return;
  }
  notification = m;
  overlay_ = Overlay::NOTIFICATION;
  overlayStart_ = now;
  overlayDur_ = m.durMs ? m.durMs : config.notifDurMs;
  notification.durMs = overlayDur_;
  if (base_ == Screen::TELEPROMPTER && tp.playing()) {
    tpWasPlaying_ = true;
    tp.pause();
  }
  touch(now);
}

void DeviceState::showReminder(const ReminderModel& m, uint32_t now) {
  if (asleep()) {
    if (m.pri >= 2) {
      wake(now);
    } else {
      qRem_ = m;
      queuedRem_ = true;
      return;
    }
  }
  if (overlay_ == Overlay::VOICE) {
    qRem_ = m;
    queuedRem_ = true;
    return;
  }
  if (overlay_ == Overlay::NOTIFICATION) {
    qNotif_ = notification;
    queuedNotif_ = true;
  }
  reminder = m;
  overlay_ = Overlay::REMINDER;
  overlayStart_ = now;
  overlayDur_ = m.durMs;
  if (base_ == Screen::TELEPROMPTER && (tp.playing() || tpWasPlaying_)) {
    tpHeldByReminder_ = true;
    tp.pause();
    tpWasPlaying_ = false;
  }
  touch(now);
}

void DeviceState::dismissOverlay(uint32_t now) {
  queuedRem_ = false;
  if (overlay_ == Overlay::NOTIFICATION || overlay_ == Overlay::REMINDER) endOverlay(now);
}

void DeviceState::endOverlay(uint32_t now) {
  Overlay prev = overlay_;
  overlay_ = Overlay::NONE;
  if ((prev == Overlay::NOTIFICATION || prev == Overlay::VOICE) && tpWasPlaying_ && base_ == Screen::TELEPROMPTER &&
      !queuedRem_) {
    tp.play(now);
    tpWasPlaying_ = false;
  }
  if (queuedRem_) {
    queuedRem_ = false;
    showReminder(qRem_, now);
  } else if (queuedNotif_) {
    queuedNotif_ = false;
    showNotification(qNotif_, now);
  }
}

void DeviceState::setVoice(VoiceState s, const char* t, uint32_t now) {
  copyStr(voice.text, t, sizeof(voice.text));
  voice.state = s;
  if (s == VoiceState::IDLE) {
    if (overlay_ == Overlay::VOICE) endOverlay(now);
    return;
  }
  if (asleep()) wake(now);
  if (overlay_ == Overlay::REMINDER) {
    qRem_ = reminder;
    queuedRem_ = true;
  }
  overlay_ = Overlay::VOICE;
  if (base_ == Screen::TELEPROMPTER && tp.playing()) {
    tpWasPlaying_ = true;
    tp.pause();
  }
  touch(now);
}

void DeviceState::pushMicLevel(uint8_t level) {
  memmove(voice.levels, voice.levels + 1, sizeof(voice.levels) - 1);
  voice.levels[sizeof(voice.levels) - 1] = level > 12 ? 12 : level;
}

void DeviceState::tpControl(TpAction a, uint32_t intervalMs, uint32_t now) {
  switch (a) {
    case TpAction::PLAY:
      tpHeldByReminder_ = false;
      if (overlay_ == Overlay::REMINDER) {
        queuedRem_ = false;
        overlay_ = Overlay::NONE;
      }
      base_ = Screen::TELEPROMPTER;
      tp.play(now);
      break;
    case TpAction::PAUSE:
      tp.pause();
      tpWasPlaying_ = false;
      break;
    case TpAction::NEXT: tp.next(); break;
    case TpAction::PREV: tp.prev(); break;
    case TpAction::RESTART: tp.restart(now); break;
    case TpAction::SPEED: tp.setInterval(intervalMs); break;
    case TpAction::STOP:
      tp.stop();
      tpHeldByReminder_ = false;
      if (base_ == Screen::TELEPROMPTER) base_ = Screen::STANDBY;
      break;
  }
  touch(now);
}

void DeviceState::sleep(uint32_t now) {
  (void)now;
  if (base_ == Screen::SLEEP) return;
  beforeSleep_ = isRestorable(base_) ? base_ : Screen::STANDBY;
  base_ = Screen::SLEEP;
  overlay_ = Overlay::NONE;
  tp.pause();
  tpWasPlaying_ = false;
}

void DeviceState::wake(uint32_t now) {
  if (base_ != Screen::SLEEP) return;
  base_ = connected_ ? beforeSleep_ : Screen::DISCONNECTED;
  touch(now);
  if (queuedRem_) {
    queuedRem_ = false;
    showReminder(qRem_, now);
  } else if (queuedNotif_) {
    queuedNotif_ = false;
    showNotification(qNotif_, now);
  }
}

void DeviceState::render(Framebuffer& fb, uint32_t now) const {
  fb.clear();
  Renderer r(fb);
  switch (visible()) {
    case Screen::BOOT: r.boot(status); break;
    case Screen::PAIRING: r.pairing(pairing); break;
    case Screen::STANDBY: r.standby(status); break;
    case Screen::DASHBOARD: r.dashboard(dashboard, status); break;
    case Screen::LISTENING: r.listening(voice); break;
    case Screen::PROCESSING: r.processing(voice, now); break;
    case Screen::TELEPROMPTER: {
      if (!tp.active()) {
        TextModel t;
        memset(&t, 0, sizeof(t));
        copyStr(t.title, "PROMPTER", sizeof(t.title));
        t.lineCount = 1;
        copyStr(t.lines[0], "NO SCRIPT LOADED", LINE_CAP);
        r.textCard(t, status);
      } else {
        TpView v;
        tp.view(v);
        r.teleprompter(v);
      }
      break;
    }
    case Screen::NOTIFICATION: {
      uint32_t el = now - overlayStart_;
      r.notification(notification, el >= overlayDur_ ? 0 : overlayDur_ - el);
      break;
    }
    case Screen::REMINDER: r.reminder(reminder, tpHeldByReminder_ && base_ == Screen::TELEPROMPTER, tp.line()); break;
    case Screen::MEETING: r.meeting(meeting); break;
    case Screen::FOLLOWUPS: r.followups(followups); break;
    case Screen::AI: r.ai(ai); break;
    case Screen::DIAGNOSTICS: r.diagnostics(diag); break;
    case Screen::DISCONNECTED: r.disconnected(status, now); break;
    case Screen::SLEEP: r.sleep(); break;
    case Screen::ERROR: r.error(error); break;
    case Screen::TEXT: r.textCard(text, status); break;
  }
}

}  // namespace edith
