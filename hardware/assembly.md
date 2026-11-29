# Assembly & optics experimentation

Status: **not validated on hardware.** These are the intended steps.

## 1. Bench (breadboard)
1. Wire per [wiring.md](wiring.md). Flash firmware (`python3 scripts/edith.py flash --yes`).
2. The OLED shows the boot screen, then **LINK LOST / WAITING FOR PHONE**.
3. `python3 scripts/edith.py diag` - expect `OLED on I2C: found` and a mic peak above -90 dBFS when you speak.
4. In the app: Device > Hardware > Scan > select `EDITH-XXXX` > enter the 6-digit code shown on the OLED.

## 2. Optics
The OLED faces the prism; the prism folds the image 90 degrees towards the eye; the convex lens moves the
virtual image far enough away to focus on.

1. Mount OLED, prism and lens on a strip of card first; adjust spacing until text is sharp at arm's length.
2. If text appears mirrored, enable **Device > Display & optics > Mirror horizontally** (or vertically).
   The setting is saved on the glasses (NVS) and re-applied by the app on every connection.
3. Use **Mirror test** in Diagnostics: "<- LEFT RIGHT ->" must read correctly through the optics.
4. Set brightness as low as is readable (OLED life and battery).
5. Use **Font test**; if SMALL is hard to read through the lens, use Medium or Large in the teleprompter.

## 3. Frame
1. Mount the ESP32 on the temple arm (or in a pocket with a short cable), OLED + prism at the lens corner.
2. Route the INMP441 to the front of the frame, port facing forward, away from the ESP32 antenna.
3. Mount the mute switch where it can be felt without looking.
4. Strain-relieve every wire; hot glue only on non-heat parts.

## Acceptance (physical prototype)
Only after real tests verify: display readable through optics, mic capture with sensible levels,
BLE link + reconnection, Wi-Fi audio streaming, end-to-end "EDITH, show my dashboard".
