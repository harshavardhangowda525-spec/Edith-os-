"""Generate protocol/test-vectors.json from the Python reference implementation.

Run:  python3 -m edith_sim.vectors  (from the simulator/ directory)
"""
import hashlib
import hmac
import json
import pathlib

from .protocol import (FLAG_ACK_REQUESTED, MSG, Frame, encode_audio, encode_frame, encode_json,
                       fragment, crc16_ccitt_false)

OUT = pathlib.Path(__file__).resolve().parents[2] / "protocol" / "test-vectors.json"


def build() -> dict:
    crc = [{"ascii": s, "crc": crc16_ccitt_false(s.encode())} for s in ["123456789", "", "EDITH"]]

    frames = []
    for name, t, flags, mid, payload in [
        ("hello", MSG["HELLO"], FLAG_ACK_REQUESTED, 1,
         {"proto": 1, "min": 1, "app": "1.0.0", "t": 1764400000, "tz": 330}),
        ("ack", MSG["ACK"], 0, 2, {"ref": 1, "ok": True, "code": 0}),
        ("heartbeat", MSG["HEARTBEAT"], 0, 65535, {"t": 1764400005}),
        ("empty_caps_query", MSG["CAPS_QUERY"], 0, 7, {}),
        ("tp_control_utf8", MSG["TP_CONTROL"], FLAG_ACK_REQUESTED, 300, {"action": "pause", "note": "café"}),
    ]:
        p = encode_json(payload)
        frames.append({"name": name, "type": t, "flags": flags, "msgId": mid, "fragIndex": 0,
                       "fragCount": 1, "payload": p.decode("utf-8"),
                       "hex": encode_frame(Frame(t, flags, mid, 0, 1, p)).hex()})

    long_lines = ["Line %02d of a long teleprompter chunk." % i for i in range(16)]
    frag = []
    for name, t, mid, ack, max_frame, payload in [
        ("tp_chunk_mtu20", MSG["TP_CHUNK"], 42, True, 20, {"id": "s1", "start": 0, "lines": long_lines[:3]}),
        ("tp_chunk_mtu244", MSG["TP_CHUNK"], 43, True, 244, {"id": "s1", "start": 16, "lines": long_lines}),
        ("dashboard_single", MSG["DASHBOARD"], 44, True, 244,
         {"tiles": [{"icon": "cal", "value": "16:30", "label": "MEET"}], "footer": "NEXT: DEMO"}),
    ]:
        p = encode_json(payload)
        frag.append({"name": name, "type": t, "msgId": mid, "ack": ack, "maxFrame": max_frame,
                     "payload": p.decode("utf-8"),
                     "frames": [f.hex() for f in fragment(t, mid, p, max_frame, ack)]})

    good = bytes.fromhex(frames[1]["hex"])
    bad_crc = bytearray(good); bad_crc[-1] ^= 0xFF
    bad_magic = bytearray(good); bad_magic[0] = 0xEE
    bad_len = good[:-3]
    future = encode_frame(Frame(MSG["HELLO"], 0, 5, 0, 1, b"{}", version=2))
    bad_frag = encode_frame(Frame(MSG["TEXT"], 0, 6, 3, 2, b"{}"))
    invalid = [
        {"name": "bad_crc", "hex": bytes(bad_crc).hex(), "reason": "crc"},
        {"name": "bad_magic", "hex": bytes(bad_magic).hex(), "reason": "magic"},
        {"name": "truncated", "hex": bad_len.hex(), "reason": "length"},
        {"name": "future_version", "hex": future.hex(), "reason": "version"},
        {"name": "frag_index_out_of_range", "hex": bad_frag.hex(), "reason": "fragment"},
        {"name": "too_short", "hex": "ed01", "reason": "short"},
    ]

    samples = [0, 1000, -1000, 32767, -32768, 12]
    audio = [{"seq": 7, "samples": samples, "clipped": True, "hex": encode_audio(7, samples, True).hex()}]

    token = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
    nonce = "0f1e2d3c4b5a69788796a5b4c3d2e1f0"
    mac = hmac.new(bytes.fromhex(token), nonce.encode("ascii"), hashlib.sha256).hexdigest()
    auth = [{"token": token, "nonce": nonce, "hmac": mac,
             "note": "HMAC-SHA256 key = token bytes (hex-decoded), message = nonce as ASCII hex string"}]

    return {"protocol": 1, "crc16": crc, "frames": frames, "fragmentation": frag,
            "invalid": invalid, "audio": audio, "auth": auth}


def main():
    OUT.write_text(json.dumps(build(), indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()
