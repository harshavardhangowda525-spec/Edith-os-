#include <stdio.h>
#include <string.h>
#include <unity.h>

#include <vector>

#include "../render_fixtures.h"
#include "crc.h"
#include "device_state.h"
#include "protocol.h"
#include "renderer.h"
#include "sha256.h"
#include "vectors.h"

using namespace edith;

static std::vector<uint8_t> unhex(const char* h) {
  std::vector<uint8_t> out;
  size_t n = strlen(h);
  for (size_t i = 0; i + 1 < n; i += 2) {
    unsigned v;
    sscanf(h + i, "%2x", &v);
    out.push_back((uint8_t)v);
  }
  return out;
}

void setUp() {}
void tearDown() {}

static void test_crc16_check() {
  TEST_ASSERT_EQUAL_HEX16(0x29B1, crc16((const uint8_t*)"123456789", 9));
}

static void test_frame_vectors() {
  for (const FrameVec& v : FRAME_VECS) {
    std::vector<uint8_t> enc(512);
    size_t n = encodeFrame((uint8_t)v.type, (uint8_t)v.flags, (uint16_t)v.msgId, 0, 1, (const uint8_t*)v.payload,
                           (uint16_t)strlen(v.payload), enc.data(), enc.size());
    std::vector<uint8_t> want = unhex(v.hex);
    TEST_ASSERT_EQUAL_MESSAGE(want.size(), n, v.name);
    TEST_ASSERT_EQUAL_MEMORY_MESSAGE(want.data(), enc.data(), n, v.name);
    FrameView f;
    TEST_ASSERT_TRUE(decodeFrame(want.data(), want.size(), f) == DecodeStatus::OK);
    TEST_ASSERT_EQUAL(v.type, f.type);
    TEST_ASSERT_EQUAL(v.msgId, f.msgId);
  }
}

static DecodeStatus reasonToStatus(const char* r) {
  if (!strcmp(r, "crc")) return DecodeStatus::CRC;
  if (!strcmp(r, "magic")) return DecodeStatus::MAGIC;
  if (!strcmp(r, "length")) return DecodeStatus::LENGTH;
  if (!strcmp(r, "version")) return DecodeStatus::VERSION;
  if (!strcmp(r, "fragment")) return DecodeStatus::FRAGMENT;
  return DecodeStatus::SHORT;
}

static void test_invalid_vectors() {
  for (const InvalidVec& v : INVALID_VECS) {
    std::vector<uint8_t> d = unhex(v.hex);
    FrameView f;
    TEST_ASSERT_TRUE_MESSAGE(decodeFrame(d.data(), d.size(), f) == reasonToStatus(v.reason), v.name);
  }
}

struct Collect {
  std::vector<std::vector<uint8_t> > frames;
};
static void sink(const uint8_t* fr, size_t len, void* ctx) {
  ((Collect*)ctx)->frames.push_back(std::vector<uint8_t>(fr, fr + len));
}

static void test_fragmentation_vectors_and_reassembly_out_of_order() {
  for (const FragVec& v : FRAG_VECS) {
    Collect c;
    uint16_t n = fragmentMessage((uint8_t)v.type, (uint16_t)v.msgId, (const uint8_t*)v.payload, strlen(v.payload),
                                 (size_t)v.maxFrame, v.ack, sink, &c);
    TEST_ASSERT_EQUAL_MESSAGE(v.frameCount, n, v.name);
    for (int i = 0; i < v.frameCount; ++i) {
      std::vector<uint8_t> want = unhex(v.frames[i]);
      TEST_ASSERT_EQUAL_MEMORY_MESSAGE(want.data(), c.frames[i].data(), want.size(), v.name);
    }
    Reassembler* r = new Reassembler();
    Message m;
    bool done = false;
    for (int i = v.frameCount - 1; i >= 0; --i) done = r->push(c.frames[i].data(), c.frames[i].size(), 0, m);
    TEST_ASSERT_TRUE_MESSAGE(done, v.name);
    TEST_ASSERT_FALSE(m.duplicate);
    TEST_ASSERT_EQUAL(strlen(v.payload), m.length);
    TEST_ASSERT_EQUAL_MEMORY(v.payload, m.payload, m.length);
    delete r;
  }
}

static void test_duplicate_and_timeout() {
  Reassembler* r = new Reassembler();
  Collect c;
  const char* p = "{\"lines\":[\"hi\"]}";
  fragmentMessage(MSG_TEXT, 9, (const uint8_t*)p, strlen(p), 244, true, sink, &c);
  Message m;
  TEST_ASSERT_TRUE(r->push(c.frames[0].data(), c.frames[0].size(), 0, m));
  TEST_ASSERT_FALSE(m.duplicate);
  TEST_ASSERT_TRUE(r->push(c.frames[0].data(), c.frames[0].size(), 10, m));
  TEST_ASSERT_TRUE(m.duplicate);
  TEST_ASSERT_TRUE(m.ackRequested());

  Collect c2;
  std::vector<uint8_t> big(100, 'x');
  fragmentMessage(MSG_TP_CHUNK, 11, big.data(), big.size(), 20, false, sink, &c2);
  for (size_t i = 0; i + 1 < c2.frames.size(); ++i) TEST_ASSERT_FALSE(r->push(c2.frames[i].data(), c2.frames[i].size(), 0, m));
  TEST_ASSERT_FALSE(r->push(c2.frames.back().data(), c2.frames.back().size(), 5000, m));
  delete r;
}

static void test_text_metrics() {
  TEST_ASSERT_EQUAL(21, charsPerLine(Font::SMALL, 128));
  TEST_ASSERT_EQUAL(20, charsPerLine(Font::SMALL, TP_TEXT_W));
  TEST_ASSERT_EQUAL(17, charsPerLine(Font::BOLD, TP_TEXT_W));
  TEST_ASSERT_EQUAL(10, charsPerLine(Font::LARGE, TP_TEXT_W));
  TEST_ASSERT_EQUAL(5 * 6 - 1, textWidth("HELLO", Font::SMALL));
  TEST_ASSERT_EQUAL(5, tpVisibleRows(Font::SMALL));
  TEST_ASSERT_EQUAL(3, tpVisibleRows(Font::LARGE));
}

static void test_mirroring() {
  Framebuffer a, b;
  a.setPixel(0, 0);
  a.transformed(b, true, false);
  TEST_ASSERT_TRUE(b.getPixel(127, 0));
  a.transformed(b, false, true);
  TEST_ASSERT_TRUE(b.getPixel(0, 63));
  a.transformed(b, true, true);
  TEST_ASSERT_TRUE(b.getPixel(127, 63));
}

static void test_reminder_interrupts_and_restores_teleprompter() {
  DeviceState* s = new DeviceState();
  uint32_t now = fixtures::build(8, *s);  // reminder over teleprompter at line 13
  TEST_ASSERT_TRUE(s->visible() == Screen::REMINDER);
  TEST_ASSERT_FALSE(s->tp.playing());
  TEST_ASSERT_EQUAL(13, s->tp.line());
  s->tick(now + 60000);  // reminder (dur 0) stays until dismissed; prompter does not advance
  TEST_ASSERT_TRUE(s->visible() == Screen::REMINDER);
  TEST_ASSERT_EQUAL(13, s->tp.line());
  s->tpControl(TpAction::PLAY, 0, now + 60000);  // "EDITH, continue"
  TEST_ASSERT_TRUE(s->visible() == Screen::TELEPROMPTER);
  TEST_ASSERT_TRUE(s->tp.playing());
  TEST_ASSERT_EQUAL(13, s->tp.line());
  delete s;
}

static void test_notification_expires_and_resumes_prompter() {
  DeviceState* s = new DeviceState();
  uint32_t now = 0;
  fixtures::teleprompterAt13(*s, now);
  NotificationModel n;
  memset(&n, 0, sizeof(n));
  copyStr(n.app, "GM", sizeof(n.app));
  n.durMs = 3000;
  s->showNotification(n, now);
  TEST_ASSERT_TRUE(s->visible() == Screen::NOTIFICATION);
  TEST_ASSERT_FALSE(s->tp.playing());
  s->tick(now + 3000);
  TEST_ASSERT_TRUE(s->visible() == Screen::TELEPROMPTER);
  TEST_ASSERT_TRUE(s->tp.playing());
  delete s;
}

static void test_teleprompter_need_and_end() {
  DeviceState* s = new DeviceState();
  uint32_t now = 0;
  fixtures::teleprompterAt13(*s, now);
  TEST_ASSERT_EQUAL(16, s->tp.need());
  for (int i = 0; i < 40; ++i) s->tpControl(TpAction::NEXT, 0, now);
  TEST_ASSERT_EQUAL(37, s->tp.line());  // clamps at last line
  delete s;
}

static void test_disconnect_and_reconnect_restores_screen() {
  DeviceState* s = new DeviceState();
  fixtures::build(13, *s);
  TEST_ASSERT_TRUE(s->visible() == Screen::DISCONNECTED);
  s->onConnected(4000);
  TEST_ASSERT_TRUE(s->visible() == Screen::DASHBOARD);
  delete s;
}

static void test_sleep_queues_low_priority_and_urgent_wakes() {
  DeviceState* s = new DeviceState();
  s->onConnected(0);
  s->showBase(Screen::DASHBOARD, 0);
  s->sleep(0);
  NotificationModel n;
  memset(&n, 0, sizeof(n));
  s->showNotification(n, 10);
  TEST_ASSERT_TRUE(s->visible() == Screen::SLEEP);
  ReminderModel r;
  memset(&r, 0, sizeof(r));
  r.pri = 2;
  s->showReminder(r, 20);
  TEST_ASSERT_TRUE(s->visible() == Screen::REMINDER);
  s->dismissOverlay(30);
  TEST_ASSERT_TRUE(s->visible() == Screen::NOTIFICATION);  // queued notification shown next
  delete s;
}

static void test_screen_timeout_to_standby() {
  DeviceState* s = new DeviceState();
  s->onConnected(0);
  s->config.timeoutS = 30;
  s->showBase(Screen::MEETING, 0);
  s->tick(29000);
  TEST_ASSERT_TRUE(s->visible() == Screen::MEETING);
  s->tick(30000);
  TEST_ASSERT_TRUE(s->visible() == Screen::STANDBY);
  delete s;
}

static void test_all_fixtures_render_nonempty_and_in_bounds() {
  for (int i = 0; i < fixtures::COUNT; ++i) {
    DeviceState* s = new DeviceState();
    uint32_t now = fixtures::build(i, *s);
    Framebuffer fb;
    s->render(fb, now);
    int lit = 0;
    for (int b = 0; b < Framebuffer::BYTES; ++b) lit += __builtin_popcount(fb.data()[b]);
    TEST_ASSERT_TRUE_MESSAGE(lit > 0, fixtures::NAMES[i]);
    delete s;
  }
}

static void test_hmac_auth_vector() {
  uint8_t key[32];
  TEST_ASSERT_EQUAL(32, fromHex(AUTH_TOKEN, key, sizeof(key)));
  uint8_t mac[32];
  hmacSha256(key, 32, (const uint8_t*)AUTH_NONCE, strlen(AUTH_NONCE), mac);
  char hex[65];
  toHex(mac, 32, hex);
  TEST_ASSERT_EQUAL_STRING(AUTH_HMAC, hex);
  uint8_t d[32];
  sha256((const uint8_t*)"abc", 3, d);
  toHex(d, 32, hex);
  TEST_ASSERT_EQUAL_STRING("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex);
}

int main(int, char**) {
  UNITY_BEGIN();
  RUN_TEST(test_crc16_check);
  RUN_TEST(test_frame_vectors);
  RUN_TEST(test_invalid_vectors);
  RUN_TEST(test_fragmentation_vectors_and_reassembly_out_of_order);
  RUN_TEST(test_duplicate_and_timeout);
  RUN_TEST(test_text_metrics);
  RUN_TEST(test_mirroring);
  RUN_TEST(test_reminder_interrupts_and_restores_teleprompter);
  RUN_TEST(test_notification_expires_and_resumes_prompter);
  RUN_TEST(test_teleprompter_need_and_end);
  RUN_TEST(test_disconnect_and_reconnect_restores_screen);
  RUN_TEST(test_sleep_queues_low_priority_and_urgent_wakes);
  RUN_TEST(test_screen_timeout_to_standby);
  RUN_TEST(test_all_fixtures_render_nonempty_and_in_bounds);
  RUN_TEST(test_hmac_auth_vector);
  return UNITY_END();
}
