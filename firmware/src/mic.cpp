#include "mic.h"

#include <driver/i2s.h>
#include <freertos/queue.h>
#include <math.h>

#include "board_config.h"

static const i2s_port_t PORT = I2S_NUM_0;

bool Mic::begin() {
  pinMode(board::MUTE_SWITCH, INPUT_PULLUP);
  pinMode(board::MIC_LED, OUTPUT);
  digitalWrite(board::MIC_LED, LOW);
  bool high = digitalRead(board::MUTE_SWITCH) == HIGH;
  muted_ = board::MUTE_WHEN_HIGH ? high : !high;
  lastRaw_ = high;

  i2s_config_t cfg = {};
  cfg.mode = (i2s_mode_t)(I2S_MODE_MASTER | I2S_MODE_RX);
  cfg.sample_rate = board::MIC_RATE;
  cfg.bits_per_sample = I2S_BITS_PER_SAMPLE_32BIT;
  cfg.channel_format = I2S_CHANNEL_FMT_ONLY_LEFT;
  cfg.communication_format = I2S_COMM_FORMAT_STAND_I2S;
  cfg.intr_alloc_flags = ESP_INTR_FLAG_LEVEL1;
  cfg.dma_buf_count = 4;
  cfg.dma_buf_len = 256;
  cfg.use_apll = false;
  i2s_pin_config_t pins = {};
  pins.mck_io_num = I2S_PIN_NO_CHANGE;
  pins.bck_io_num = board::MIC_SCK;
  pins.ws_io_num = board::MIC_WS;
  pins.data_out_num = I2S_PIN_NO_CHANGE;
  pins.data_in_num = board::MIC_SD;
  if (i2s_driver_install(PORT, &cfg, 0, nullptr) != ESP_OK) return false;
  if (i2s_set_pin(PORT, &pins) != ESP_OK) return false;
  i2s_stop(PORT);
  queue_ = xQueueCreate(4, sizeof(Frame));
  if (!queue_) return false;
  ok_ = true;
  xTaskCreatePinnedToCore(taskEntry, "mic", 4096, this, 5, nullptr, 0);
  return true;
}

void Mic::pollSwitch(uint32_t now) {
  int raw = digitalRead(board::MUTE_SWITCH) == HIGH;
  if (raw != lastRaw_) {
    lastRaw_ = raw;
    rawSince_ = now;
    return;
  }
  if (now - rawSince_ < 30) return;  // 30 ms debounce
  bool m = board::MUTE_WHEN_HIGH ? raw : !raw;
  if (m != muted_) {
    muted_ = m;
    changed_ = true;
    updateCapture();
  }
}

void Mic::setStreaming(bool on) {
  streaming_ = on;
  updateCapture();
}

void Mic::updateCapture() {
  bool want = ok_ && !muted_ && (streaming_ || diag_);
  if (want == capturing_) return;
  capturing_ = want;
  if (want) {
    i2s_zero_dma_buffer(PORT);
    i2s_start(PORT);
  } else {
    i2s_stop(PORT);
    if (queue_) xQueueReset((QueueHandle_t)queue_);
  }
  digitalWrite(board::MIC_LED, want ? HIGH : LOW);  // visible microphone activity indicator
}

void Mic::taskEntry(void* self) { static_cast<Mic*>(self)->taskLoop(); }

void Mic::taskLoop() {
  static int32_t raw[FRAME_SAMPLES];
  static Frame frame;
  for (;;) {
    if (!capturing_) {
      vTaskDelay(pdMS_TO_TICKS(20));
      continue;
    }
    size_t got = 0;
    if (i2s_read(PORT, raw, sizeof(raw), &got, pdMS_TO_TICKS(100)) != ESP_OK || got == 0) continue;
    if (!capturing_) continue;  // muted while reading: discard
    int n = (int)(got / sizeof(int32_t));
    uint16_t peak = 0;
    bool clip = false;
    for (int i = 0; i < n; ++i) {
      int32_t s = raw[i] >> board::MIC_SHIFT;
      if (s > 32767) { s = 32767; clip = true; }
      if (s < -32768) { s = -32768; clip = true; }
      frame.samples[i] = (int16_t)s;
      uint16_t a = (uint16_t)(s < 0 ? -s : s);
      if (a > peak) peak = a;
    }
    for (int i = n; i < FRAME_SAMPLES; ++i) frame.samples[i] = 0;
    if (peak > 0) signalSeen_ = true;
    peakDb_ = peak > 0 ? (int)(20.0f * log10f(peak / 32768.0f)) : -90;
    frame.seq = seq_++;
    frame.peak = peak;
    frame.clipped = clip;
    if (streaming_ && xQueueSend((QueueHandle_t)queue_, &frame, 0) != pdTRUE) dropped_++;
  }
}

bool Mic::pop(Frame& out) {
  return queue_ && xQueueReceive((QueueHandle_t)queue_, &out, 0) == pdTRUE;
}

uint8_t Mic::level12() const {
  int v = (peakDb_ + 60) / 5;  // -60 dBFS..0 -> 0..12
  return (uint8_t)(v < 0 ? 0 : (v > 12 ? 12 : v));
}

int Mic::measure(uint32_t ms) {
  if (!ok_ || muted_) return -90;
  diag_ = true;
  updateCapture();
  delay(ms);  // diagnostics only; called from command handler, watchdog timeout is 10 s
  diag_ = false;
  updateCapture();
  return peakDb_;
}
