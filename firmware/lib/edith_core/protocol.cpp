#include "protocol.h"

#include <string.h>

#include "crc.h"

namespace edith {

bool isKnownType(uint8_t t) {
  switch (t) {
    case MSG_HELLO: case MSG_DEVICE_INFO: case MSG_CAPS_QUERY: case MSG_ACK: case MSG_ERROR:
    case MSG_HEARTBEAT: case MSG_SHOW_SCREEN: case MSG_TEXT: case MSG_DASHBOARD: case MSG_NOTIFICATION:
    case MSG_REMINDER: case MSG_MEETING: case MSG_FOLLOWUPS: case MSG_AI_RESPONSE: case MSG_VOICE_STATE:
    case MSG_TP_INIT: case MSG_TP_CHUNK: case MSG_TP_CONTROL: case MSG_TP_STATUS: case MSG_MIC_CONFIG:
    case MSG_MIC_STATE: case MSG_INPUT_EVENT: case MSG_HW_STATUS: case MSG_DIAG_RUN: case MSG_DIAG_RESULT:
    case MSG_LOG: case MSG_CONFIG_SET: case MSG_WIFI_CONFIG: case MSG_SYSTEM:
      return true;
    default:
      return false;
  }
}

size_t encodeFrame(uint8_t type, uint8_t flags, uint16_t msgId, uint8_t fragIndex, uint8_t fragCount,
                   const uint8_t* payload, uint16_t len, uint8_t* out, size_t outCap) {
  size_t total = FRAME_OVERHEAD + len;
  if (outCap < total) return 0;
  out[0] = PROTO_MAGIC;
  out[1] = PROTO_VERSION;
  out[2] = type;
  out[3] = flags;
  out[4] = (uint8_t)(msgId & 0xFF);
  out[5] = (uint8_t)(msgId >> 8);
  out[6] = fragIndex;
  out[7] = fragCount;
  out[8] = (uint8_t)(len & 0xFF);
  out[9] = (uint8_t)(len >> 8);
  if (len) memcpy(out + HEADER_SIZE, payload, len);
  uint16_t c = crc16(out, HEADER_SIZE + len);
  out[HEADER_SIZE + len] = (uint8_t)(c & 0xFF);
  out[HEADER_SIZE + len + 1] = (uint8_t)(c >> 8);
  return total;
}

DecodeStatus decodeFrame(const uint8_t* d, size_t len, FrameView& f) {
  if (len < FRAME_OVERHEAD) return DecodeStatus::SHORT;
  if (d[0] != PROTO_MAGIC) return DecodeStatus::MAGIC;
  uint16_t plen = (uint16_t)(d[8] | (d[9] << 8));
  if (HEADER_SIZE + (size_t)plen + 2 != len) return DecodeStatus::LENGTH;
  uint16_t crc = (uint16_t)(d[len - 2] | (d[len - 1] << 8));
  if (crc16(d, len - 2) != crc) return DecodeStatus::CRC;
  if (d[1] > PROTO_VERSION) return DecodeStatus::VERSION;
  uint8_t idx = d[6], cnt = d[7], flags = d[3];
  if (cnt == 0 || idx >= cnt) return DecodeStatus::FRAGMENT;
  if (((flags & FLAG_FRAGMENTED) != 0) != (cnt > 1)) return DecodeStatus::FRAGMENT;
  f.version = d[1];
  f.type = d[2];
  f.flags = flags;
  f.msgId = (uint16_t)(d[4] | (d[5] << 8));
  f.fragIndex = idx;
  f.fragCount = cnt;
  f.payload = d + HEADER_SIZE;
  f.length = plen;
  return DecodeStatus::OK;
}

uint16_t fragmentMessage(uint8_t type, uint16_t msgId, const uint8_t* payload, size_t len, size_t maxFrame,
                         bool ack, FrameSink sink, void* ctx) {
  if (maxFrame <= FRAME_OVERHEAD || len > MAX_PAYLOAD) return 0;
  size_t chunk = maxFrame - FRAME_OVERHEAD;
  size_t count = len == 0 ? 1 : (len + chunk - 1) / chunk;
  if (count > 255) return 0;
  uint8_t flags = (uint8_t)((ack ? FLAG_ACK_REQUESTED : 0) | (count > 1 ? FLAG_FRAGMENTED : 0));
  uint8_t buf[256 + FRAME_OVERHEAD];
  if (maxFrame > sizeof(buf)) return 0;
  for (size_t i = 0; i < count; ++i) {
    size_t off = i * chunk;
    size_t n = (len - off) < chunk ? (len - off) : chunk;
    if (len == 0) n = 0;
    size_t w = encodeFrame(type, flags, msgId, (uint8_t)i, (uint8_t)count, payload + off, (uint16_t)n, buf, sizeof(buf));
    if (!w) return 0;
    sink(buf, w, ctx);
  }
  return (uint16_t)count;
}

Reassembler::Reassembler() { reset(); }

void Reassembler::reset() {
  for (uint8_t i = 0; i < MAX_CONCURRENT; ++i) slots_[i].used = false;
  doneCount_ = 0;
  doneHead_ = 0;
  errors_ = 0;
  lastStatus_ = DecodeStatus::OK;
}

bool Reassembler::seenDone(uint16_t id) const {
  for (uint8_t i = 0; i < doneCount_; ++i)
    if (done_[i] == id) return true;
  return false;
}

void Reassembler::markDone(uint16_t id) {
  done_[doneHead_] = id;
  doneHead_ = (uint8_t)((doneHead_ + 1) % DUP_WINDOW);
  if (doneCount_ < DUP_WINDOW) doneCount_++;
}

bool Reassembler::push(const uint8_t* frame, size_t len, uint32_t now, Message& out) {
  FrameView f;
  lastStatus_ = decodeFrame(frame, len, f);
  if (lastStatus_ != DecodeStatus::OK) {
    errors_++;
    return false;
  }
  for (uint8_t i = 0; i < MAX_CONCURRENT; ++i)
    if (slots_[i].used && (uint32_t)(now - slots_[i].started) > REASSEMBLY_TIMEOUT_MS) slots_[i].used = false;

  if (seenDone(f.msgId)) {
    if (f.fragIndex == f.fragCount - 1) {
      out.type = f.type; out.flags = f.flags; out.msgId = f.msgId;
      out.payload = nullptr; out.length = 0; out.duplicate = true;
      return true;
    }
    return false;
  }
  if (f.fragCount == 1) {
    markDone(f.msgId);
    out.type = f.type; out.flags = f.flags; out.msgId = f.msgId;
    out.payload = f.payload; out.length = f.length; out.duplicate = false;
    return true;
  }
  if (f.fragCount > MAX_FRAGS) {
    errors_++;
    return false;
  }
  Slot* s = nullptr;
  for (uint8_t i = 0; i < MAX_CONCURRENT; ++i)
    if (slots_[i].used && slots_[i].msgId == f.msgId) s = &slots_[i];
  if (!s) {
    for (uint8_t i = 0; i < MAX_CONCURRENT && !s; ++i)
      if (!slots_[i].used) s = &slots_[i];
    if (!s) {  // evict oldest
      s = &slots_[0];
      for (uint8_t i = 1; i < MAX_CONCURRENT; ++i)
        if ((uint32_t)(now - slots_[i].started) > (uint32_t)(now - s->started)) s = &slots_[i];
    }
    s->used = true; s->msgId = f.msgId; s->type = f.type; s->flags = f.flags;
    s->count = f.fragCount; s->received = 0; s->started = now; s->used_bytes = 0;
    for (uint8_t i = 0; i < MAX_FRAGS; ++i) s->have[i] = false;
  }
  if (s->count != f.fragCount || s->type != f.type) {
    errors_++;
    s->used = false;
    return false;
  }
  if (s->have[f.fragIndex]) return false;
  if ((size_t)s->used_bytes + f.length > SLOT_CAP) {
    errors_++;
    s->used = false;
    return false;
  }
  memcpy(s->data + s->used_bytes, f.payload, f.length);
  s->fragOff[f.fragIndex] = s->used_bytes;
  s->fragLen[f.fragIndex] = f.length;
  s->have[f.fragIndex] = true;
  s->used_bytes = (uint16_t)(s->used_bytes + f.length);
  s->received++;
  if (s->received < s->count) return false;

  size_t pos = 0;
  for (uint8_t i = 0; i < s->count; ++i) {
    memcpy(assembled_ + pos, s->data + s->fragOff[i], s->fragLen[i]);
    pos += s->fragLen[i];
  }
  s->used = false;
  markDone(s->msgId);
  out.type = s->type; out.flags = s->flags; out.msgId = s->msgId;
  out.payload = assembled_; out.length = pos; out.duplicate = false;
  return true;
}

}  // namespace edith
