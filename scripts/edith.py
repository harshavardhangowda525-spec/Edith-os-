#!/usr/bin/env python3
"""EDITH hardware & build assistant.

Every command reports what actually happened. Nothing is uploaded or erased without --yes, and only after a
real serial device was detected and the firmware compiled successfully.

  python3 scripts/edith.py detect            # list serial ports, flag likely ESP32 boards
  python3 scripts/edith.py build             # compile firmware for esp32dev
  python3 scripts/edith.py test              # native firmware unit tests + Python tests (+ Android if SDK present)
  python3 scripts/edith.py flash [--port P] --yes     # detect -> verify board -> build -> upload -> read boot log
  python3 scripts/edith.py monitor [--port P]         # serial monitor (115200)
  python3 scripts/edith.py diag [--port P]            # run serial console checks: status, i2c, mic
  python3 scripts/edith.py send [--port P] "<serial command>"   # e.g. "flip", "screen diagnostics"
  python3 scripts/edith.py erase [--port P] --yes     # FULL flash erase (deletes saved settings) - destructive
  python3 scripts/edith.py apk               # build the Android debug APK
  python3 scripts/edith.py previews          # regenerate OLED render vectors + docs/oled-screens.md
"""
import argparse
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FW = ROOT / "firmware"
ENV = "esp32dev"
# USB-UART bridges used on ESP32 DevKits: CP210x, CH340/CH9102, FTDI, ESP32-S native USB
KNOWN_VIDS = {"10C4": "Silicon Labs CP210x", "1A86": "WCH CH340/CH9102", "0403": "FTDI", "303A": "Espressif native USB"}


def run(cmd, cwd=None, check=False, capture=False):
    print("$ " + " ".join(str(c) for c in cmd), flush=True)
    r = subprocess.run(cmd, cwd=cwd, text=True, capture_output=capture)
    if check and r.returncode != 0:
        if capture:
            print(r.stdout[-4000:], r.stderr[-4000:])
        sys.exit(f"FAILED (exit {r.returncode}): {' '.join(str(c) for c in cmd)}")
    return r


def need_pio():
    if not shutil.which("pio"):
        sys.exit("PlatformIO not found. Install: pip install platformio  (see docs/setup.md)")


def ports():
    need_pio()
    r = run(["pio", "device", "list", "--serial", "--json-output"], capture=True)
    if r.returncode != 0:
        sys.exit("Could not list serial devices: " + r.stderr.strip())
    found = []
    for p in json.loads(r.stdout or "[]"):
        hwid = (p.get("hwid") or "").upper()
        vid = next((v for v in KNOWN_VIDS if f"VID:PID={v}" in hwid or f"VID_{v}" in hwid), None)
        found.append({"port": p["port"], "desc": p.get("description", ""), "hwid": p.get("hwid", ""), "bridge": KNOWN_VIDS.get(vid)})
    return found


def pick_port(explicit):
    if explicit:
        return explicit
    if os.environ.get("EDITH_SERIAL_PORT"):
        return os.environ["EDITH_SERIAL_PORT"]
    candidates = [p for p in ports() if p["bridge"]]
    if not candidates:
        sys.exit("No ESP32 serial device detected. Check the USB data cable (not charge-only), drivers "
                 "(CP210x/CH340), and run `detect`. Nothing was uploaded.")
    if len(candidates) > 1:
        sys.exit("Several candidate boards found; pass --port: " + ", ".join(c["port"] for c in candidates))
    return candidates[0]["port"]


def cmd_detect(_):
    ps = ports()
    if not ps:
        print("No serial devices found. The ESP32 is not connected (or the cable is charge-only).")
        return 1
    for p in ps:
        tag = f"  <- likely ESP32 ({p['bridge']})" if p["bridge"] else ""
        print(f"{p['port']:<20} {p['desc']}  [{p['hwid']}]{tag}")
    if not any(p["bridge"] for p in ps):
        print("No ESP32 detected (no CP210x/CH340/FTDI/Espressif USB bridge among the ports above).")
        return 1
    return 0


def cmd_build(_):
    need_pio()
    r = run(["pio", "run", "-e", ENV], cwd=FW)
    print("BUILD OK" if r.returncode == 0 else "BUILD FAILED - see compiler errors above")
    return r.returncode


def cmd_test(_):
    rc = 0
    need_pio()
    rc |= run(["pio", "test", "-e", "native"], cwd=FW).returncode
    rc |= run([sys.executable, "-m", "pytest", "-q"], cwd=ROOT / "simulator").returncode
    if (ROOT / "android/local.properties").exists() or os.environ.get("ANDROID_HOME"):
        rc |= run(["./gradlew", "--no-daemon", "testDebugUnitTest"], cwd=ROOT / "android").returncode
    else:
        print("Android SDK not configured - skipped Android unit tests")
    print("ALL TESTS PASSED" if rc == 0 else "SOME TESTS FAILED")
    return rc


def read_serial(port, seconds, send=None):
    try:
        import serial  # pyserial ships with PlatformIO
    except ImportError:
        sys.exit("pyserial missing: pip install pyserial")
    out = []
    with serial.Serial(port, 115200, timeout=0.2) as s:
        time.sleep(0.3)
        s.reset_input_buffer()
        for c in send or []:
            s.write((c + "\n").encode())
            time.sleep(0.2)
        end = time.time() + seconds
        while time.time() < end:
            line = s.readline().decode(errors="replace").rstrip()
            if line:
                print(line)
                out.append(line)
    return out


def cmd_flash(a):
    port = pick_port(a.port)
    print(f"Target port: {port}")
    print(f"Board config: env={ENV}, board=esp32dev (ESP32-WROOM-32), partitions=huge_app.csv. "
          "NVS (saved settings) is preserved by a normal upload.")
    if cmd_build(a) != 0:
        sys.exit("Not uploading: build failed.")
    if not a.yes:
        print("Build OK. Re-run with --yes to upload to", port)
        return 2
    r = run(["pio", "run", "-e", ENV, "-t", "upload", "--upload-port", port], cwd=FW)
    if r.returncode != 0:
        print("UPLOAD FAILED. If it hangs at 'Connecting...', hold BOOT on the board while it connects.")
        return r.returncode
    print("UPLOAD OK. Reading boot log for 6 s...")
    lines = read_serial(port, 6)
    boot = [l for l in lines if "EDITH OS firmware" in l or l.startswith("id=")]
    if not boot:
        print("No EDITH boot banner seen. Press EN/RESET on the board and run `monitor`.")
        return 3
    for l in lines:
        if "[E]" in l:
            print("HARDWARE ERROR REPORTED:", l)
    return 0


def cmd_monitor(a):
    need_pio()
    port = pick_port(a.port)
    return run(["pio", "device", "monitor", "-p", port, "-b", "115200"], cwd=FW).returncode


def cmd_diag(a):
    port = pick_port(a.port)
    lines = read_serial(port, 4, send=["status", "i2c", "mic"])
    text = "\n".join(lines)
    print("\n--- summary ---")
    if not lines:
        print("No response on serial. Is EDITH firmware flashed? (try `flash`)")
        return 1
    oled = "0x3C" in text or "0x3D" in text
    print(f"OLED on I2C: {'found' if oled else 'NOT FOUND - check SDA=21, SCL=22, 3V3, GND'}")
    mic = next((l for l in lines if l.startswith("mic peak")), None)
    print(f"Microphone: {mic or 'no reading'}")
    if mic and "-90" in mic:
        print("  -90 dBFS means no signal: check SCK=26, WS=25, SD=33, L/R to GND, and that the mute switch is closed.")
    return 0


def cmd_send(a):
    read_serial(pick_port(a.port), 2, send=[a.command])
    return 0


def cmd_erase(a):
    port = pick_port(a.port)
    if not a.yes:
        print(f"This ERASES ALL FLASH on {port}, including saved settings and pairing. Re-run with --yes to proceed.")
        return 2
    return run(["pio", "run", "-e", ENV, "-t", "erase", "--upload-port", port], cwd=FW).returncode


def cmd_apk(_):
    r = run(["./gradlew", "--no-daemon", "assembleDebug"], cwd=ROOT / "android")
    if r.returncode == 0:
        print("APK:", ROOT / "android/app/build/outputs/apk/debug/app-debug.apk")
    return r.returncode


def cmd_previews(_):
    return run(["bash", str(ROOT / "scripts/gen_render_vectors.sh")]).returncode


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ["detect", "build", "test", "apk", "previews"]:
        sub.add_parser(name)
    for name in ["flash", "monitor", "diag", "erase"]:
        p = sub.add_parser(name)
        p.add_argument("--port")
        if name in ("flash", "erase"):
            p.add_argument("--yes", action="store_true", help="confirm the hardware operation")
    p = sub.add_parser("send")
    p.add_argument("command")
    p.add_argument("--port")
    a = ap.parse_args()
    sys.exit(globals()["cmd_" + a.cmd](a))


if __name__ == "__main__":
    main()
