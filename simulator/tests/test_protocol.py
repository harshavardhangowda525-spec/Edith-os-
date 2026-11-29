import json
import pathlib

import pytest

from edith_sim.protocol import (MSG, FrameError, MsgIdGen, Reassembler, crc16_ccitt_false,
                                decode_audio, decode_frame, encode_audio, encode_json, fragment)

VECTORS = json.loads((pathlib.Path(__file__).resolve().parents[2] / "protocol" / "test-vectors.json").read_text())


def test_crc_check_value():
    assert crc16_ccitt_false(b"123456789") == 0x29B1


@pytest.mark.parametrize("v", VECTORS["frames"], ids=lambda v: v["name"])
def test_frame_vectors_decode(v):
    f = decode_frame(bytes.fromhex(v["hex"]))
    assert (f.type, f.flags, f.msg_id) == (v["type"], v["flags"], v["msgId"])
    assert f.payload.decode() == v["payload"]


@pytest.mark.parametrize("v", VECTORS["invalid"], ids=lambda v: v["name"])
def test_invalid_frames_rejected(v):
    with pytest.raises(FrameError) as e:
        decode_frame(bytes.fromhex(v["hex"]))
    assert e.value.reason == v["reason"]


@pytest.mark.parametrize("v", VECTORS["fragmentation"], ids=lambda v: v["name"])
def test_fragmentation_roundtrip(v):
    frames = fragment(v["type"], v["msgId"], v["payload"].encode(), v["maxFrame"], v["ack"])
    assert [f.hex() for f in frames] == v["frames"]
    assert all(len(f) <= v["maxFrame"] for f in frames)
    r = Reassembler()
    out = None
    for f in reversed(frames):  # out of order delivery
        out = r.push(f) or out
    msg, dup = out
    assert not dup and msg.payload.decode() == v["payload"]


def test_duplicate_detection_and_ack_resend():
    r = Reassembler()
    f = fragment(MSG["TEXT"], 9, encode_json({"lines": ["hi"]}), 244, ack=True)[0]
    msg, dup = r.push(f)
    assert not dup
    msg2, dup2 = r.push(f)
    assert dup2 and msg2.ack_requested


def test_reassembly_timeout_drops_partial():
    now = [0.0]
    r = Reassembler(clock=lambda: now[0])
    frames = fragment(MSG["TP_CHUNK"], 11, b"x" * 100, 20)
    for f in frames[:-1]:
        assert r.push(f) is None
    now[0] = 5.0
    assert r.push(frames[-1]) is None  # partial was dropped, the last fragment alone cannot complete


def test_payload_limit():
    with pytest.raises(FrameError):
        fragment(MSG["TEXT"], 1, b"x" * 9000, 244)


def test_msg_id_wraps_skipping_zero():
    g = MsgIdGen(65534)
    assert [g.next(), g.next(), g.next()] == [65534, 65535, 1]


def test_audio_vector():
    v = VECTORS["audio"][0]
    assert encode_audio(v["seq"], v["samples"], v["clipped"]).hex() == v["hex"]
    d = decode_audio(bytes.fromhex(v["hex"]))
    assert d["samples"] == v["samples"] and d["clipped"] and d["seq"] == 7
    assert d["peak"] == 32768
