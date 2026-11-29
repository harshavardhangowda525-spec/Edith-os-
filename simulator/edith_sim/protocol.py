"""Reference implementation of the EDITH Link Protocol v1 (see protocol/PROTOCOL.md).

This module is the source of truth used to generate protocol/test-vectors.json.
The Kotlin (Android) and C++ (firmware) implementations are tested against those vectors.
"""
from __future__ import annotations

import json
import time
from dataclasses import dataclass, field

MAGIC = 0xED
VERSION = 1
HEADER_SIZE = 10
CRC_SIZE = 2
OVERHEAD = HEADER_SIZE + CRC_SIZE
MAX_PAYLOAD = 8192
MAX_FRAGMENTS = 255
REASSEMBLY_TIMEOUT_S = 3.0
DUP_WINDOW = 32
MAX_CONCURRENT = 4

FLAG_ACK_REQUESTED = 0x01
FLAG_FRAGMENTED = 0x02

MSG = {
    "HELLO": 0x01, "DEVICE_INFO": 0x02, "CAPS_QUERY": 0x03, "ACK": 0x04, "ERROR": 0x05,
    "HEARTBEAT": 0x06, "SHOW_SCREEN": 0x10, "TEXT": 0x11, "DASHBOARD": 0x12,
    "NOTIFICATION": 0x13, "REMINDER": 0x14, "MEETING": 0x15, "FOLLOWUPS": 0x16,
    "AI_RESPONSE": 0x17, "VOICE_STATE": 0x18, "TP_INIT": 0x20, "TP_CHUNK": 0x21,
    "TP_CONTROL": 0x22, "TP_STATUS": 0x23, "MIC_CONFIG": 0x30, "MIC_STATE": 0x31,
    "INPUT_EVENT": 0x32, "HW_STATUS": 0x40, "DIAG_RUN": 0x41, "DIAG_RESULT": 0x42,
    "LOG": 0x43, "CONFIG_SET": 0x50, "WIFI_CONFIG": 0x51, "SYSTEM": 0x52,
}
MSG_NAME = {v: k for k, v in MSG.items()}


class FrameError(ValueError):
    def __init__(self, reason: str):
        super().__init__(reason)
        self.reason = reason


def crc16_ccitt_false(data: bytes) -> int:
    crc = 0xFFFF
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021) & 0xFFFF if crc & 0x8000 else (crc << 1) & 0xFFFF
    return crc


@dataclass
class Frame:
    type: int
    flags: int
    msg_id: int
    frag_index: int
    frag_count: int
    payload: bytes
    version: int = VERSION


def encode_frame(f: Frame) -> bytes:
    if len(f.payload) > 0xFFFF:
        raise FrameError("payload too large")
    header = bytes([
        MAGIC, f.version, f.type, f.flags,
        f.msg_id & 0xFF, (f.msg_id >> 8) & 0xFF,
        f.frag_index, f.frag_count,
        len(f.payload) & 0xFF, (len(f.payload) >> 8) & 0xFF,
    ])
    body = header + f.payload
    crc = crc16_ccitt_false(body)
    return body + bytes([crc & 0xFF, (crc >> 8) & 0xFF])


def decode_frame(data: bytes) -> Frame:
    if len(data) < OVERHEAD:
        raise FrameError("short")
    if data[0] != MAGIC:
        raise FrameError("magic")
    length = data[8] | (data[9] << 8)
    if HEADER_SIZE + length + CRC_SIZE != len(data):
        raise FrameError("length")
    crc = data[-2] | (data[-1] << 8)
    if crc16_ccitt_false(data[:-2]) != crc:
        raise FrameError("crc")
    version = data[1]
    if version > VERSION:
        raise FrameError("version")
    frag_index, frag_count, flags = data[6], data[7], data[3]
    if frag_count == 0 or frag_index >= frag_count:
        raise FrameError("fragment")
    if bool(flags & FLAG_FRAGMENTED) != (frag_count > 1):
        raise FrameError("fragment")
    return Frame(type=data[2], flags=flags, msg_id=data[4] | (data[5] << 8),
                 frag_index=frag_index, frag_count=frag_count,
                 payload=bytes(data[HEADER_SIZE:HEADER_SIZE + length]), version=version)


def encode_json(obj: dict) -> bytes:
    """Compact, key-order-preserving JSON, identical across implementations."""
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def fragment(msg_type: int, msg_id: int, payload: bytes, max_frame: int, ack: bool = False) -> list[bytes]:
    if len(payload) > MAX_PAYLOAD:
        raise FrameError("too_large")
    chunk = max_frame - OVERHEAD
    if chunk <= 0:
        raise FrameError("mtu")
    parts = [payload[i:i + chunk] for i in range(0, len(payload), chunk)] or [b""]
    if len(parts) > MAX_FRAGMENTS:
        raise FrameError("too_large")
    flags = (FLAG_ACK_REQUESTED if ack else 0) | (FLAG_FRAGMENTED if len(parts) > 1 else 0)
    return [encode_frame(Frame(msg_type, flags, msg_id, i, len(parts), p)) for i, p in enumerate(parts)]


@dataclass
class Message:
    type: int
    msg_id: int
    flags: int
    payload: bytes

    @property
    def ack_requested(self) -> bool:
        return bool(self.flags & FLAG_ACK_REQUESTED)

    def json(self) -> dict:
        return json.loads(self.payload.decode("utf-8")) if self.payload else {}


@dataclass
class _Pending:
    type: int
    flags: int
    count: int
    started: float
    parts: dict = field(default_factory=dict)


class Reassembler:
    """Collects fragments; returns (message, is_duplicate) when complete."""

    def __init__(self, clock=time.monotonic):
        self._clock = clock
        self._pending: dict[int, _Pending] = {}
        self._done: list[int] = []
        self.errors = 0

    def push(self, frame_bytes: bytes):
        try:
            f = decode_frame(frame_bytes)
        except FrameError:
            self.errors += 1
            return None
        now = self._clock()
        for mid in [m for m, p in self._pending.items() if now - p.started > REASSEMBLY_TIMEOUT_S]:
            del self._pending[mid]
        if f.msg_id in self._done:
            if f.frag_index == f.frag_count - 1 or f.frag_count == 1:
                return Message(f.type, f.msg_id, f.flags, b""), True
            return None
        if f.frag_count == 1:
            return self._complete(Message(f.type, f.msg_id, f.flags, f.payload))
        p = self._pending.get(f.msg_id)
        if p is None:
            if len(self._pending) >= MAX_CONCURRENT:
                oldest = min(self._pending, key=lambda m: self._pending[m].started)
                del self._pending[oldest]
            p = self._pending[f.msg_id] = _Pending(f.type, f.flags, f.frag_count, now)
        if f.frag_count != p.count or f.type != p.type:
            self.errors += 1
            del self._pending[f.msg_id]
            return None
        p.parts.setdefault(f.frag_index, f.payload)
        if len(p.parts) == p.count:
            del self._pending[f.msg_id]
            data = b"".join(p.parts[i] for i in range(p.count))
            if len(data) > MAX_PAYLOAD:
                self.errors += 1
                return None
            return self._complete(Message(p.type, f.msg_id, p.flags, data))
        return None

    def _complete(self, msg: Message):
        self._done.append(msg.msg_id)
        if len(self._done) > DUP_WINDOW:
            self._done.pop(0)
        return msg, False


class MsgIdGen:
    def __init__(self, start: int = 1):
        self._next = start

    def next(self) -> int:
        v = self._next
        self._next = 1 if self._next >= 0xFFFF else self._next + 1
        return v


# ---- audio frames -------------------------------------------------------
AUDIO_MAGIC = 0xEA
AUDIO_HEADER = 12


def encode_audio(seq: int, samples: list[int], clipped: bool = False) -> bytes:
    peak = max((abs(s) for s in samples), default=0)
    peak = min(peak, 0xFFFF)
    out = bytearray([AUDIO_MAGIC, 1, 1 if clipped else 0, 0])
    out += seq.to_bytes(4, "little") + len(samples).to_bytes(2, "little") + peak.to_bytes(2, "little")
    for s in samples:
        out += int(s).to_bytes(2, "little", signed=True)
    return bytes(out)


def decode_audio(data: bytes) -> dict:
    if len(data) < AUDIO_HEADER or data[0] != AUDIO_MAGIC or data[1] != 1:
        raise FrameError("audio_header")
    n = int.from_bytes(data[8:10], "little")
    if len(data) != AUDIO_HEADER + 2 * n:
        raise FrameError("audio_length")
    samples = [int.from_bytes(data[12 + 2 * i:14 + 2 * i], "little", signed=True) for i in range(n)]
    return {"clipped": bool(data[2] & 1), "seq": int.from_bytes(data[4:8], "little"),
            "peak": int.from_bytes(data[10:12], "little"), "samples": samples}
