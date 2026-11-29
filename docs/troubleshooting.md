# Troubleshooting

| Symptom | Check |
|---|---|
| `detect` finds no ESP32 | Data-capable USB cable; CP210x/CH340 driver; try another port. |
| Upload stuck at `Connecting....` | Hold **BOOT**, tap **EN**, release BOOT when writing starts. |
| OLED blank, serial says `E10 OLED not found` | SDA=21, SCL=22 swapped? 3V3/GND? `python3 scripts/edith.py send i2c` should list 0x3C or 0x3D. |
| OLED text mirrored through the prism | Device > Display & optics > Mirror horizontally. |
| Mic peak -90 dBFS | Mute switch open? (open = muted). SCK=26/WS=25/SD=33, L/R to GND, 3V3 only. |
| `E11 I2S init failed` | Another peripheral on I2S0 or wrong pins in `board_config.h`. |
| App cannot find glasses | Bluetooth permission; glasses advertising (Disconnected screen); already bonded to another phone (factory reset). |
| Pairing code dialog never appears | Remove the old bond in Android Bluetooth settings and in Device > Forget. |
| Audio never streams | Phone and glasses on the same 2.4 GHz Wi-Fi; Device > Wi-Fi audio > Send; Voice > Stream glasses microphone on; router client isolation off. |
| Reminders late | Allow exact alarms; MIUI Autostart + No battery restrictions. |
| "AI provider not configured" | Expected until Settings > AI provider is set. Built-in commands work without it. |
