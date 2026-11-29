#pragma once
// EDITH Link Protocol v1 - see protocol/PROTOCOL.md
#include <stddef.h>
#include <stdint.h>

namespace edith {

static const uint8_t PROTO_MAGIC = 0xED;
static const uint8_t PROTO_VERSION = 1;
static const size_t HEADER_SIZE = 10;
static const size_t FRAME_OVERHEAD = 12;
static const size_t MAX_PAYLOAD = 8192;
static const uint8_t FLAG_ACK_REQUESTED = 0x01;
static const uint8_t FLAG_FRAGMENTED = 0x02;
static const uint32_t REASSEMBLY_TIMEOUT_MS = 3000;
static const uint8_t DUP_WINDOW = 32;
static const uint8_t MAX_CONCURRENT = 4;

enum MsgType : uint8_t {
  MSG_HELLO = 0x01, MSG_DEVICE_INFO = 0x02, MSG_CAPS_QUERY = 0x03, MSG_ACK = 0x04, MSG_ERROR = 0x05,
  MSG_HEARTBEAT = 0x06, MSG_SHOW_SCREEN = 0x10, MSG_TEXT = 0x11, MSG_DASHBOARD = 0x12,
  MSG_NOTIFICATION = 0x13, MSG_REMINDER = 0x14, MSG_MEETING = 0x15, MSG_FOLLOWUPS = 0x16,
  MSG_AI_RESPONSE = 0x17, MSG_VOICE_STATE = 0x18, MSG_TP_INIT = 0x20, MSG_TP_CHUNK = 0x21,
  MSG_TP_CONTROL = 0x22, MSG_TP_STATUS = 0x23, MSG_MIC_CONFIG = 0x30, MSG_MIC_STATE = 0x31,
  MSG_INPUT_EVENT = 0x32, MSG_HW_STATUS = 0x40, MSG_DIAG_RUN = 0x41, MSG_DIAG_RESULT = 0x42,
  MSG_LOG = 0x43, MSG_CONFIG_SET = 0x50, MSG_WIFI_CONFIG = 0x51, MSG_SYSTEM = 0x52
};

enum ErrorCode : uint8_t {
  E_NONE = 0, E_CRC = 1, E_VERSION = 2, E_BAD_PAYLOAD = 3, E_UNKNOWN_TYPE = 4, E_TOO_LARGE = 5,
  E_BUSY = 6, E_NOT_ALLOWED = 7, E_OLED_NOT_FOUND = 10, E_I2S_INIT = 11, E_MIC_NO_SIGNAL = 12,
  E_WIFI_FAILED = 13
};

enum class DecodeStatus : uint8_t { OK, SHORT, MAGIC, LENGTH, CRC, VERSION, FRAGMENT };

bool isKnownType(uint8_t type);

struct FrameView {
  uint8_t version;
  uint8_t type;
  uint8_t flags;
  uint16_t msgId;
  uint8_t fragIndex;
  uint8_t fragCount;
  const uint8_t* payload;
  uint16_t length;
};

// Encodes one frame into out (capacity outCap). Returns bytes written or 0 on error.
size_t encodeFrame(uint8_t type, uint8_t flags, uint16_t msgId, uint8_t fragIndex, uint8_t fragCount,
                   const uint8_t* payload, uint16_t len, uint8_t* out, size_t outCap);

DecodeStatus decodeFrame(const uint8_t* data, size_t len, FrameView& out);

// Splits a payload into frames of at most maxFrame bytes and calls sink for each frame.
// Returns number of frames, 0 on error (too large / mtu too small).
typedef void (*FrameSink)(const uint8_t* frame, size_t len, void* ctx);
uint16_t fragmentMessage(uint8_t type, uint16_t msgId, const uint8_t* payload, size_t len, size_t maxFrame,
                         bool ack, FrameSink sink, void* ctx);

struct Message {
  uint8_t type;
  uint8_t flags;
  uint16_t msgId;
  const uint8_t* payload;  // valid until next push()
  size_t length;
  bool duplicate;
  bool ackRequested() const { return (flags & FLAG_ACK_REQUESTED) != 0; }
};

// Fixed-memory reassembler. The ESP32 accepts reassembled payloads up to SLOT_CAP (2048) bytes and
// up to 64 fragments; larger messages are rejected with E_TOO_LARGE. The phone side accepts 8192.
class Reassembler {
 public:
  static const size_t SLOT_CAP = 2048;
  Reassembler();
  // Returns true when a complete message (or a duplicate of a completed one) is available in out.
  bool push(const uint8_t* frame, size_t len, uint32_t nowMs, Message& out);
  uint32_t errors() const { return errors_; }
  DecodeStatus lastStatus() const { return lastStatus_; }
  void reset();

 private:
  static const uint8_t MAX_FRAGS = 64;
  struct Slot {
    bool used;
    uint16_t msgId;
    uint8_t type, flags, count, received;
    uint32_t started;
    uint16_t used_bytes;
    uint16_t fragOff[MAX_FRAGS];
    uint16_t fragLen[MAX_FRAGS];
    bool have[MAX_FRAGS];
    uint8_t data[SLOT_CAP];  // fragments stored in arrival order
  };
  bool seenDone(uint16_t id) const;
  void markDone(uint16_t id);
  Slot slots_[MAX_CONCURRENT];
  uint16_t done_[DUP_WINDOW];
  uint8_t doneCount_, doneHead_;
  uint8_t assembled_[SLOT_CAP];
  uint32_t errors_;
  DecodeStatus lastStatus_;
};

class MsgIdGen {
 public:
  explicit MsgIdGen(uint16_t start = 1) : next_(start == 0 ? 1 : start) {}
  uint16_t next() {
    uint16_t v = next_;
    next_ = (next_ == 0xFFFF) ? 1 : (uint16_t)(next_ + 1);
    return v;
  }

 private:
  uint16_t next_;
};

}  // namespace edith
