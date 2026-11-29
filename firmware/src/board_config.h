#pragma once
// EDITH board definition - ESP32-WROOM-32 DevKit (38-pin or 30-pin "ESP32 DEVKIT V1").
// PROVISIONAL: verify against the actual board silkscreen and module datasheets before wiring.
// See hardware/board-definition.md for the pin audit (flash pins, strapping pins, input-only pins).
//
// Change pins here only. All firmware modules read these constants.

#ifndef EDITH_FW_VERSION
#define EDITH_FW_VERSION "1.0.0"
#endif

namespace board {
// SSD1306 0.96" OLED, I2C, powered from 3V3
static const int OLED_SDA = 21;
static const int OLED_SCL = 22;
static const uint32_t I2C_HZ = 400000;
static const uint8_t OLED_ADDR_PRIMARY = 0x3C;   // most 0.96" modules
static const uint8_t OLED_ADDR_SECONDARY = 0x3D; // modules with the address resistor moved

// INMP441 I2S MEMS microphone, powered from 3V3, L/R tied to GND (left channel)
static const int MIC_SCK = 26;  // BCLK
static const int MIC_WS = 25;   // LRCLK
static const int MIC_SD = 33;   // data out of the mic (input to ESP32)
static const uint32_t MIC_RATE = 16000;
static const int MIC_SHIFT = 14;  // 24-bit sample in 32-bit slot -> 16-bit with headroom

// Physical mute switch: GPIO32 with internal pull-up.
//   switch CLOSED to GND  -> microphone LIVE
//   switch OPEN / wire broken -> MUTED (fail-safe)
static const int MUTE_SWITCH = 32;
static const bool MUTE_WHEN_HIGH = true;

// Optional on-board LED used as microphone activity indicator (GPIO2 on most DevKits).
static const int MIC_LED = 2;

// Battery measurement: NOT fitted on the V1 prototype. Keep -1 so the firmware reports "unavailable".
static const int BATTERY_ADC = -1;
}  // namespace board
