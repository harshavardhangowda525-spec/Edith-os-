"""Fake glasses microphone: streams audio to the EDITH app's Wi-Fi audio server exactly like the ESP32.

Usage (development only):
  python3 -m edith_sim.fake_device --host 192.168.1.20 --port 8787 --token <64 hex> [--wav speech.wav | --tone]

The token is the one the app generated in Device > Wi-Fi audio link ("Show audio token", debug builds only). Audio is synthetic or from a file you provide;
nothing is recorded.
"""
import argparse
import asyncio
import hashlib
import hmac
import json
import math
import wave

import websockets

from .protocol import encode_audio

RATE = 16000
FRAME = 512


def auth_reply(token_hex: str, challenge: str, device_id: str) -> str:
    mac = hmac.new(bytes.fromhex(token_hex), challenge.encode("ascii"), hashlib.sha256).hexdigest()
    return json.dumps({"auth": mac, "id": device_id})


def tone_frames(seconds: float):
    n = int(seconds * RATE)
    for start in range(0, n, FRAME):
        yield [int(8000 * math.sin(2 * math.pi * 440 * (start + i) / RATE)) for i in range(FRAME)]


def wav_frames(path: str):
    with wave.open(path, "rb") as w:
        if w.getframerate() != RATE or w.getnchannels() != 1 or w.getsampwidth() != 2:
            raise SystemExit("WAV must be 16 kHz, mono, 16-bit PCM")
        while True:
            data = w.readframes(FRAME)
            if not data:
                break
            s = [int.from_bytes(data[i:i + 2], "little", signed=True) for i in range(0, len(data), 2)]
            yield s + [0] * (FRAME - len(s))


async def run(host, port, token, frames, device_id="EDITH-SIMPY"):
    async with websockets.connect(f"ws://{host}:{port}/audio") as ws:
        hello = json.loads(await ws.recv())
        await ws.send(auth_reply(token, hello["challenge"], device_id))
        ok = json.loads(await ws.recv())
        if not ok.get("ok"):
            raise SystemExit("authentication rejected")
        print("authenticated; streaming")
        for seq, samples in enumerate(frames):
            clipped = any(abs(x) >= 32767 for x in samples)
            await ws.send(encode_audio(seq, samples, clipped))
            await asyncio.sleep(FRAME / RATE)
        print(f"sent {seq + 1} frames")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", required=True)
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--token", required=True)
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--wav")
    g.add_argument("--tone", action="store_true")
    ap.add_argument("--seconds", type=float, default=3.0)
    a = ap.parse_args()
    frames = wav_frames(a.wav) if a.wav else tone_frames(a.seconds)
    asyncio.run(run(a.host, a.port, a.token, frames))


if __name__ == "__main__":
    main()
