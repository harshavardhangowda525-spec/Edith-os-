# CLAUDE.md - EDITH OS

EDITH (Everyday Digital Intelligence and Task Hub): smart-glasses prototype by Infinity Web & Apps.
ESP32 + SSD1306 OLED behind a prism + INMP441 mic, controlled by an Android companion app (POCO C55).
Hardware budget <= Rs 1,500. No mandatory paid services.

## Architecture

```
Android app (Kotlin/Compose)                         ESP32 firmware (PlatformIO/Arduino)
 ui/  -> AppGraph (EdithApp.kt)                       src/main.cpp  loop: BLE rx -> handler -> state -> render
 device/DeviceManager --LinkChannel--> BleTransport ===BLE GATT=== src/ble_link (NimBLE, passkey on OLED)
                       \-> VirtualDevice (simulation)  lib/edith_core (portable, unit-tested):
 oled/ (Kotlin PORT of edith_core renderer+state)        protocol, renderer, device_state, sha256
 audio/AudioServer  <==Wi-Fi WS (HMAC auth)==========  src/audio_stream + src/mic (I2S task, mute GPIO32)
 voice/ Vosk wake word + STT -> command/CommandEngine
 notify/ teleprompter/ reminders/ business/ ai/ data/(Room, Settings, Keystore SecretStore)
```

* **Protocol:** `protocol/PROTOCOL.md` (v1). Any change must update the Python reference
  (`simulator/edith_sim/protocol.py`), regenerate vectors (`python3 scripts/gen_test_vectors.py`), and keep
  Kotlin + C++ passing.
* **Rendering parity:** the Kotlin files in `android/.../oled/` are line-by-line ports of
  `firmware/lib/edith_core/{renderer,device_state}.cpp`. After changing either side run
  `bash scripts/gen_render_vectors.sh` and `./gradlew testDebugUnitTest` (RenderParityTest must pass).
* **Font/icons:** edit `simulator/edith_sim/font.py`, then `python3 scripts/gen_display_assets.py`. Never
  edit the generated `font5x7.h` / `DisplayAssets.kt`.
* **All text wrapping happens on the phone** (`oled/TextLayout.kt`); the glasses render ready-made lines.

## Build & test commands

| Task | Command |
|---|---|
| Everything | `python3 scripts/edith.py test` |
| Firmware compile | `python3 scripts/edith.py build` (`cd firmware && pio run -e esp32dev`) |
| Firmware unit tests (host) | `cd firmware && pio test -e native` |
| Android APK | `python3 scripts/edith.py apk` |
| Android unit tests | `cd android && ./gradlew testDebugUnitTest` |
| Python tests | `cd simulator && python3 -m pytest -q` |
| OLED previews | `python3 scripts/edith.py previews` -> `docs/oled-screens.md` |

Gradle uses Google's Maven Central mirror first (`settings.gradle.kts`) because some proxies rate-limit
repo.maven.apache.org. Use `--max-workers=2` in constrained environments.

## Hardware assistant: natural-language -> action

When the user asks for a hardware operation, use `scripts/edith.py` and follow this order:
**detect port -> confirm board config -> build -> report compile errors -> get approval -> upload -> read
serial -> run relevant tests -> report actual results.**

| User says | Do |
|---|---|
| "Detect my connected ESP32" | `python3 scripts/edith.py detect` |
| "Compile the current firmware" | `python3 scripts/edith.py build` |
| "Upload the firmware" | `python3 scripts/edith.py flash` (build only) -> ask the user -> `flash --yes` |
| "Open the serial monitor" | `python3 scripts/edith.py monitor` (interactive; tell the user how to exit: Ctrl+C) |
| "Test the OLED" | `edith.py send i2c`, then `edith.py send "screen diagnostics"`; ask the user what they see |
| "Test the microphone" | `edith.py send mic` (mute switch must be closed) |
| "Diagnose the hardware" | `python3 scripts/edith.py diag` |
| "Reverse the display horizontally" | `edith.py send flip` (persists in NVS) or app Device > Mirror |
| "Change the display brightness" | app Device > Brightness, or edit default in `lib/edith_core/device_state.h` |
| "Test Bluetooth" | flash, then app Device > Hardware > Scan; confirm pairing code on OLED |
| "Fix the microphone driver" | `firmware/src/mic.cpp` + `board_config.h`; rebuild; re-run `send mic` |
| "Update firmware without losing configuration" | normal `flash --yes` (NVS is preserved). Never `erase`. |

Serial console commands (115200): `help`, `status`, `i2c`, `mic`, `screen <name>`, `flip`, `reboot`.

### Hard rules
* **Never claim** firmware was uploaded or hardware tested unless the command succeeded and the output shows it.
* **Never assume wiring is correct**; report what diagnostics actually show.
* If no board is detected, say so and offer simulation (`app Device > Simulation`) - do not report success.
* **No** `erase`, factory reset, or bond deletion without explicit user approval (`--yes` only after they say so).
* This repo's cloud sessions have no USB access; hardware commands must run on the user's laptop.

## Coding standards
* Kotlin: coroutines + Flow, no blocking on main, Compose only, Material 3 + `ui/theme` tokens. No new DI framework.
* Firmware: non-blocking `loop()`, no `delay()` > 1 ms except diagnostics (`Mic::measure`), watchdog 10 s,
  fixed-size buffers, keep `lib/edith_core` free of Arduino headers (it must compile with host g++ -std=c++11).
* Every user-visible result must reflect the real `DeliveryResult` (no optimistic success).
* Simulated data is always labelled (amber SIMULATED chip / "sample"). Never mix with real device data.
* No placeholder buttons: a control either works or is visibly disabled with a reason.

## Security & privacy
* BLE: bonded LE Secure Connections, passkey shown on OLED, encrypted characteristics.
* Wi-Fi audio: LAN only, HMAC-SHA256 challenge-response, one client; token in Android Keystore store.
* Secrets (AI key, integration keys, Wi-Fi password, audio token) only via `data/SecretStore` - never in
  settings JSON, logs or the repo. `.env.example` has placeholders only.
* Mic: mute switch open = I2S stopped, nothing sent. Audio is never written to disk.
* Notifications: only what Android exposes; masked content is not stored; retention 1-7 days.
* Settings > Privacy > Delete all EDITH data.

## Hardware limitations to respect
* 128x64 1-bit OLED: no greyscale/dimming; 21 chars x ~5 lines at SMALL. Rotation 0/180 only.
* ESP32-WROOM-32: no PSRAM -> no on-device wake word; ADC2 unusable with Wi-Fi; avoid GPIO 6-11, 12.
* Device-side max reassembled message 2048 bytes / 64 fragments.
* No battery measurement hardware -> battery always "unavailable".

## Development status (updated 2026-11-29)

| # | Milestone | Status |
|---|---|---|
| 1 | Repo architecture & docs | Done |
| 2 | Android foundations (Room, settings, Keystore, graph) | Done - builds, unit-tested |
| 3 | Virtual OLED simulation | Done - pixel-identical to firmware renderer (17 screens) |
| 4 | Teleprompter + command engine | Done - tested (parser, time parser, chunking, speed) |
| 5 | Reminders + notification permissions | Done - logic tested; Android scheduling not run on a device |
| 6 | Wireless interfaces (BLE + protocol) | Done - protocol tested on all 3 implementations; **BLE not tested on hardware** |
| 7 | ESP32 firmware | Compiles (RAM 24.5%, flash 39.8%); **never flashed** |
| 8 | Mic capture + audio transport | Implemented; auth/stream tested with Python; **I2S untested on hardware** |
| 9 | Wake word + speech | Vosk integration implemented; **not run on a device**; no custom EDITH model |
| 10 | Diagnostics | Done (app + firmware + serial console + scripts) |
| 11 | Automated tests | 15 native C++, 23 Python, 41 Android JVM tests passing |
| 12 | Install + assembly docs | Done (`docs/`, `hardware/`) |

### Not implemented / blocked (V1)
* Physical prototype acceptance: requires hardware tests (display, mic, BLE, end-to-end).
* App not yet run on the POCO C55 or an emulator (no device in the build environment). UI verified by compile only.
* Lead OS / CRM / ORBIT `/edith/v1/summary` endpoints don't exist yet (owned by the backend) - app shows disconnected.
* Gmail API (OAuth) - not in V1; previews via notifications only.
* Custom-trained wake word; on-ESP32 wake word (hardware can't).
* Rotation 90/270; battery gauge; OTA firmware updates; physical push-to-talk button on the glasses.
* Refusal fallback models for the Claude provider (declines are reported to the user instead).
* Scope exclusions per spec: screen mirroring, gestures, cameras, 3D, waveguides, audio playback.
