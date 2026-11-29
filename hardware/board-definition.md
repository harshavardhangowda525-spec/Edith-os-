# Board definition - ESP32-WROOM-32 DevKit

Source of truth in code: [`firmware/src/board_config.h`](../firmware/src/board_config.h). Change pins there only.

> **Provisional.** Verify against the silkscreen of the board you actually receive (30-pin and 38-pin
> "ESP32 DEVKIT V1" clones differ in physical order) and the datasheets of your OLED and microphone modules.

## Pin map

| Signal | ESP32 GPIO | Module pin | Notes |
|---|---|---|---|
| OLED SDA | 21 | SDA | Default I2C SDA. Module has its own pull-ups on most boards. |
| OLED SCL | 22 | SCL (SCK) | Default I2C SCL, 400 kHz. |
| OLED VCC | 3V3 | VCC | Most 0.96" SSD1306 boards accept 3.3-5 V. |
| OLED GND | GND | GND | |
| Mic SCK (BCLK) | 26 | SCK | I2S bit clock (output). |
| Mic WS (LRCLK) | 25 | WS | I2S word select (output). |
| Mic SD (data) | 33 | SD | I2S data from mic (input). |
| Mic L/R | GND | L/R | Left channel - firmware reads `ONLY_LEFT`. |
| Mic VDD | 3V3 | VDD | INMP441 is 1.8-3.3 V. **Never 5 V.** |
| Mic GND | GND | GND | |
| Mute switch | 32 | switch to GND | Internal pull-up. Closed to GND = mic live; open = muted (fail-safe). |
| Activity LED | 2 | on-board LED | Lit while the mic is capturing. |
| Battery sense | - | - | Not fitted in V1; the app shows "No sensor fitted". |

## Pin audit

| Concern | Status |
|---|---|
| Flash pins GPIO 6-11 | Not used. |
| Strapping pins 0, 2, 5, 12, 15 | Only GPIO2 (on-board LED, driven after boot). GPIO12 is not used (would select 1.8 V flash if pulled high at boot). |
| Input-only pins 34-39 | Not used (they have no pull-ups; the mute switch needs one). |
| ADC2 vs Wi-Fi | ADC2 is unusable while Wi-Fi is on; no analog inputs are used. |
| 25/26 are DAC pins | Fine as I2S digital outputs. |
| Boot with mic attached | INMP441 outputs are high-impedance until clocked; does not disturb boot. |

## Resource budget (measured at compile time, not on hardware)

* Flash: 1.25 MB of 3 MB (`huge_app.csv`, no OTA partition).
* Static RAM: 80 KB of 320 KB. Reassembler buffers 10 KB, mic queue 4 x 1 KB, framebuffer 2 x 1 KB.
* BLE (NimBLE) + Wi-Fi coexist with modem sleep enabled; expect reduced Wi-Fi throughput while BLE is active
  (audio needs ~32 KB/s, well within limits - **to be verified on hardware**).
