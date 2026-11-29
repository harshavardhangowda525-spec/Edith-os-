import asyncio
import json
import pathlib
import threading
import urllib.request
from http.server import ThreadingHTTPServer

import websockets

from edith_sim import fake_device, mock_integration
from edith_sim.protocol import decode_audio

V = json.loads((pathlib.Path(__file__).resolve().parents[2] / "protocol" / "test-vectors.json").read_text())


def test_auth_matches_shared_vector():
    a = V["auth"][0]
    assert json.loads(fake_device.auth_reply(a["token"], a["nonce"], "X"))["auth"] == a["hmac"]


def test_fake_device_streams_after_challenge():
    token = V["auth"][0]["token"]
    got = []

    async def server(ws):
        await ws.send(json.dumps({"challenge": "abc123"}))
        reply = json.loads(await ws.recv())
        assert reply["auth"] == json.loads(fake_device.auth_reply(token, "abc123", "EDITH-SIMPY"))["auth"]
        await ws.send(json.dumps({"ok": True}))
        async for m in ws:
            got.append(decode_audio(m))

    async def main():
        async with websockets.serve(server, "127.0.0.1", 0) as srv:
            port = srv.sockets[0].getsockname()[1]
            await fake_device.run("127.0.0.1", port, token, fake_device.tone_frames(0.1))
            await asyncio.sleep(0.1)

    asyncio.run(main())
    assert len(got) == 4 and got[0]["seq"] == 0 and len(got[0]["samples"]) == 512


def test_mock_integration_requires_key_and_labels_samples():
    srv = ThreadingHTTPServer(("127.0.0.1", 0), mock_integration.make_handler("k"))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    url = f"http://127.0.0.1:{srv.server_address[1]}/edith/v1/summary"
    try:
        urllib.request.urlopen(url)
        raise AssertionError("no auth accepted")
    except urllib.error.HTTPError as e:
        assert e.code == 401
    body = json.loads(urllib.request.urlopen(urllib.request.Request(url, headers={"Authorization": "Bearer k"})).read())
    assert all("SAMPLE" in f["client"] for f in body["followUps"])
    srv.shutdown()
