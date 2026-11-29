# EDITH OS 1.0

**Everyday Digital Intelligence and Task Hub**: an affordable smart-glasses assistant by Infinity Web & Apps.
An ESP32 drives a 0.96" OLED reflected through a prism. An INMP441 microphone on the frame captures your voice,
and an Android companion app does the thinking. Teleprompter, notifications, reminders, meetings, client
follow-ups and voice commands are all shown in your line of sight.

> Status: the software prototype is complete and passes its automated tests. **No physical hardware has been
> flashed or tested yet.** See [CLAUDE.md](CLAUDE.md#development-status-updated-2026-11-29) for the exact status.

```
edith-os/
  android/    Kotlin + Jetpack Compose companion app (virtual glasses built in)
  firmware/   PlatformIO ESP32 firmware (lib/edith_core is portable and host-tested)
  protocol/   Link protocol spec + shared test/render vectors
  simulator/  Python reference codec, fake glasses audio, mock business API
  scripts/    edith.py hardware/build assistant, generators
  tests/      how to run every suite
  docs/       setup, testing, troubleshooting, integrations, voice, design, OLED previews
  hardware/   board definition, wiring, BOM, assembly
```

## Quick start (no hardware needed)

```bash
python3 scripts/edith.py test   # firmware native + python + android unit tests
python3 scripts/edith.py apk    # build the app
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

The app starts in **Simulation** mode with a pixel-accurate virtual OLED that uses the same rendering code
as the firmware. Everything simulated is labelled.

## With the hardware

1. Wire it up: [hardware/wiring.md](hardware/wiring.md)
2. `python3 scripts/edith.py detect`, then `python3 scripts/edith.py flash --yes`
3. In the app, go to Device, then Hardware, then Scan. Enter the 6-digit code shown on the glasses.
4. Adjust the optics (mirror, brightness): [hardware/assembly.md](hardware/assembly.md)

## Docs
[Setup](docs/setup.md) · [Testing](docs/testing.md) · [Protocol](protocol/PROTOCOL.md) ·
[Voice](docs/voice.md) · [Integrations](docs/integrations.md) · [Troubleshooting](docs/troubleshooting.md) ·
[OLED screens](docs/oled-screens.md) · [Design](docs/design.md)
