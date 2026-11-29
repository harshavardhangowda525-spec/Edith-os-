#pragma once
// Plain data models for every OLED screen. Filled from protocol JSON by the firmware
// (src/command_handler.cpp) and by the Android virtual device (Kotlin port).
#include <stdint.h>
#include <string.h>

namespace edith {

enum class Screen : uint8_t {
  BOOT = 0, PAIRING, STANDBY, DASHBOARD, LISTENING, PROCESSING, TELEPROMPTER, NOTIFICATION,
  REMINDER, MEETING, FOLLOWUPS, AI, DIAGNOSTICS, DISCONNECTED, SLEEP, ERROR, TEXT
};
static const uint8_t SCREEN_COUNT = 17;
const char* screenName(Screen s);
bool screenFromName(const char* name, Screen& out);

enum class Font : uint8_t { SMALL = 0, BOLD = 1, LARGE = 2, DOT = 3 };
bool fontFromName(const char* name, Font& out);

// Copies at most cap-1 bytes and always terminates.
inline void copyStr(char* dst, const char* src, size_t cap) {
  if (!cap) return;
  if (!src) src = "";
  size_t n = strlen(src);
  if (n > cap - 1) n = cap - 1;
  memcpy(dst, src, n);
  dst[n] = 0;
}

static const uint8_t LINE_CAP = 24;  // 21 visible chars at SMALL + margin

struct Tile {
  char icon[8];
  char value[8];
  char label[10];
};

struct DashboardModel {
  uint8_t tileCount;
  Tile tiles[3];
  char footer[LINE_CAP];
};

struct NotificationModel {
  char app[4];
  char title[LINE_CAP];
  uint8_t lineCount;
  char lines[3][LINE_CAP];
  uint32_t durMs;
  uint8_t pri;
};

struct ReminderModel {
  char id[16];
  char title[LINE_CAP];
  char time[8];
  uint8_t lineCount;
  char lines[2][LINE_CAP];
  uint8_t pri;
  uint32_t durMs;  // 0 = until dismissed
};

struct MeetingModel {
  char time[8];
  char in[10];
  char title[LINE_CAP];
  char sub[LINE_CAP];
  uint8_t progress;  // 0..100
};

struct FollowupItem {
  char text[LINE_CAP];
  bool done;
  bool urgent;
};

struct FollowupsModel {
  uint8_t count;
  FollowupItem items[3];
};

struct AiModel {
  uint8_t pageCount;
  uint8_t page;
  char pages[8][3][LINE_CAP];
};

struct TextModel {
  char title[LINE_CAP];
  uint8_t lineCount;
  char lines[5][LINE_CAP];
};

enum class VoiceState : uint8_t { IDLE = 0, LISTENING = 1, PROCESSING = 2 };

struct VoiceModel {
  VoiceState state;
  char text[44];
  uint8_t levels[9];  // 0..12, most recent last (mic peaks)
};

struct DiagModel {
  bool oledOk;
  uint8_t i2cAddr;
  bool micOk;
  int16_t micPeakDb;   // -90..0
  bool bleConnected;
  int16_t rssi;        // dBm, 0 = unknown
  uint32_t freeHeap;
  uint32_t totalHeap;
  uint32_t uptimeS;
};

struct ErrorModel {
  uint8_t code;
  char title[16];
  uint8_t lineCount;
  char lines[3][LINE_CAP];
};

struct PairingModel {
  char code[8];  // 6 digits
  char id[12];
  uint16_t secondsLeft;
};

struct StatusInfo {
  char time[6];      // "18:42" or "--:--"
  char date[12];     // "SAT 29 NOV" or ""
  uint8_t alerts;
  char nextMeeting[6];
  bool muted;
  char fw[12];
  uint8_t bootProgress;  // 0..100
  uint8_t reconnectAttempt;
};

struct TpView {
  Font font;
  uint16_t total;
  uint16_t line;
  bool playing;
  char label[8];
  const char* rows[5];  // nullptr = not loaded yet
  uint8_t rowCount;
  uint8_t focusRow;
};

}  // namespace edith
