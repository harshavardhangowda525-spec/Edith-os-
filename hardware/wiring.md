# Wiring (breadboard prototype)

```
                 ESP32-WROOM-32 DevKit
             +---------------------------+
   3V3  o----| 3V3                   GND |----o GND (common)
             |                           |
 OLED SDA ---| GPIO21                    |
 OLED SCL ---| GPIO22                    |
             |                           |
 MIC SCK  ---| GPIO26                    |
 MIC WS   ---| GPIO25                    |
 MIC SD   ---| GPIO33                    |
             |                           |
 MUTE SW  ---| GPIO32 (pull-up)          |
             +---------------------------+

 SSD1306 OLED          INMP441 mic              Mute switch (SPDT/slide)
 VCC -> 3V3            VDD -> 3V3               common -> GPIO32
 GND -> GND            GND -> GND               LIVE throw -> GND
 SDA -> GPIO21         SCK -> GPIO26            MUTE throw -> open
 SCL -> GPIO22         WS  -> GPIO25
                       SD  -> GPIO33
                       L/R -> GND
```

Rules:

1. Power everything from the ESP32 **3V3** pin; the DevKit is powered by the USB power bank.
2. All grounds common.
3. Keep the I2S wires (SCK/WS/SD) short (< 15 cm) and away from the OLED wires.
4. **Hardware mute (recommended):** use a DPDT switch; the second pole breaks the INMP441 **VDD** line so the
   microphone is unpowered when muted, not just ignored by software.
5. Check before powering: no 5 V anywhere near the INMP441; no short between 3V3 and GND (multimeter).

First power-up check (no phone needed): `python3 scripts/edith.py flash --yes`, then `python3 scripts/edith.py diag`.
