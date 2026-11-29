# Setup

## Laptop (development)
- JDK 17+ (21 tested), Android SDK (platform 35, build-tools 34/35), Python 3.10+.
- `pip install platformio` (PlatformIO Core 6.x). First build downloads the ESP32 toolchain (~400 MB).
- `pip install -r simulator/requirements.txt`
- `android/local.properties`: `sdk.dir=/path/to/Android/Sdk` (not committed).

## Build
```bash
python3 scripts/edith.py test      # native firmware + python + android unit tests
python3 scripts/edith.py build     # firmware for esp32dev
python3 scripts/edith.py apk       # android debug APK
```

## Install the app on the POCO C55
1. Settings > About phone > tap "MIUI version" 7x > Developer options > USB debugging on.
2. `adb install -r android/app/build/outputs/apk/debug/app-debug.apk`
3. First launch runs in **Simulation** mode (virtual glasses). Everything you see is labelled SIMULATED.
4. MIUI battery management: Settings > Apps > EDITH > Autostart **on**, Battery saver **No restrictions**.
   Without this MIUI may kill the background link and delay reminders.

## Permissions (all asked in context, all optional)
| Permission | Why | Where asked |
|---|---|---|
| Nearby devices (Bluetooth) | connect to the glasses | Device > Hardware |
| Notification access | forward previews | Alerts |
| Post notifications | phone reminder alerts | Alerts / Reminders |
| Alarms & reminders (exact alarms) | on-time reminders | Reminders |
| Calendar | next meeting | Settings > Business |
| Microphone | **development only** phone-mic testing | Voice |

## Speech model
Voice > Download model (Vosk `vosk-model-small-en-in-0.4`, 36 MB, free, Apache-2.0). Stored in app storage.
Until installed, voice commands can be typed.
