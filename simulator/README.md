# Simulator

Hardware-independent tools. The main virtual device (pixel-accurate OLED, full protocol) is built into the
Android app (Device > Simulation). This folder holds:

| Module | Purpose |
|---|---|
| `edith_sim/protocol.py` | Reference implementation of the link protocol; source of `protocol/test-vectors.json` |
| `edith_sim/font.py` | Shared 5x7 font + HUD icons (generated into C++ and Kotlin) |
| `edith_sim/fake_device.py` | Streams audio to the app's Wi-Fi audio server like the glasses (dev only) |
| `edith_sim/mock_integration.py` | Mock Lead OS/CRM endpoint returning labelled SAMPLE data |

```bash
pip install -r requirements.txt
python3 -m pytest -q
```
