# EDITH Link Protocol — version 1

The EDITH Link Protocol connects the Android companion app ("phone") and the
ESP32 glasses firmware ("device"). The same frame format is used over every
transport, so the in-app **virtual device**, the Python **simulator** and the
real **ESP32** all speak exactly the same bytes.

| Transport | Used for | Direction |
|-----------|----------|-----------|
| BLE GATT (encrypted, bonded) | handshake, configuration, display data, teleprompter, control, status | both |
| Wi-Fi WebSocket (local network only, HMAC-authenticated) | microphone audio (PCM16) | device → phone |
| In-process loopback | virtual device in the app, unit tests | both |

Reference implementations:

* Kotlin: `android/app/src/main/java/com/infinitywebapps/edith/protocol/`
* C++: `firmware/lib/edith_core/` (portable, unit-tested natively)
* Python: `simulator/edith_sim/protocol.py` (generates `test-vectors.json`)

All three are tested against [`test-vectors.json`](test-vectors.json).

---

## 1. BLE GATT layout

| Item | UUID | Properties |
|------|------|------------|
| EDITH service | `e3d10001-6a4b-4f2e-9c1a-0d17e5a10001` | primary |
| RX (phone → device) | `e3d10002-6a4b-4f2e-9c1a-0d17e5a10001` | write, write-without-response, encrypted |
| TX (device → phone) | `e3d10003-6a4b-4f2e-9c1a-0d17e5a10001` | notify, encrypted |

* Advertised name: `EDITH-XXXX` (last 2 bytes of the BT MAC, hex).
* Security: LE Secure Connections, bonding, MITM protection with a **6-digit
  passkey shown on the glasses OLED** (Pairing screen). The phone user types
  the passkey. Unbonded centrals cannot read/write the characteristics.
* The phone requests ATT MTU 247. Frame size per write = `MTU - 3`. If MTU
  negotiation fails, frames must fit 20 bytes (minimum MTU 23).

## 2. Frame format

All integers little-endian.

```
offset size field
0      1    magic        0xED
1      1    version      0x01
2      1    type         message type (section 4)
3      1    flags        bit0 ACK_REQUESTED, bit1 FRAGMENTED, others 0
4      2    msgId        u16, sender-assigned, increments, wraps at 65535 -> 1 (0 is reserved)
6      1    fragIndex    0-based
7      1    fragCount    1..255 (1 = not fragmented)
8      2    length       payload bytes in THIS frame
10     n    payload      fragment of the UTF-8 JSON payload
10+n   2    crc          CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF) over bytes 0..10+n-1
```

Header 10 bytes + CRC 2 bytes = 12 bytes overhead per frame.

### Limits

| Limit | Value |
|-------|-------|
| Max reassembled payload | 8192 bytes (phone); 2048 bytes and 64 fragments on the ESP32 |
| Max fragments | 255 |
| Concurrent reassemblies per receiver | 4 |
| Reassembly timeout | 3000 ms (incomplete message dropped) |
| Duplicate window | last 32 completed msgIds |

### Validation (receiver drops the frame and counts an error if any fails)

1. Frame shorter than 12 bytes, or `10 + length + 2 != frame size`.
2. `magic != 0xED`.
3. CRC mismatch.
4. `fragCount == 0`, `fragIndex >= fragCount`, or `FRAGMENTED` flag inconsistent with `fragCount > 1`.
5. `version > 1` → drop and reply `ERROR` with code `E_VERSION` (if possible).
6. Unknown `type` → reply `ERROR` `E_UNKNOWN_TYPE` (after reassembly).
7. Payload is not valid JSON object → `ERROR` `E_BAD_PAYLOAD`.

### Fragmentation and reassembly

* The sender splits the payload into chunks of `maxFrame - 12` bytes; every
  fragment repeats the header with the same `msgId`, `type`, `flags`.
* The receiver buffers fragments by `msgId` until all `fragCount` arrived (any
  order). Duplicate fragments are ignored.
* After completion the msgId enters the duplicate window. A repeated completed
  message is **not dispatched again**, but if `ACK_REQUESTED` the ACK is re-sent
  (the first ACK was probably lost).

### Acknowledgement, timeout and retry

* A sender sets `ACK_REQUESTED` for anything that changes state (config,
  teleprompter control, display content, system actions).
* Receiver answers with an `ACK` message (`type 0x04`, never itself acked).
* Sender timeout: 1500 ms, up to 3 attempts (same msgId), then reports
  failure to the caller (`DeliveryResult.Timeout`) and the UI shows the error.
* Heartbeats and audio-state telemetry are not acked.

### Ordering

BLE GATT writes and notifications on one connection are delivered in order;
the protocol does not reorder. msgIds are monotonic per sender per connection,
so receivers may log out-of-order arrival. Teleprompter chunks carry their
absolute `start` line index, so a late chunk can never be shown at the wrong
position.

### Reconnection

* Device: advertises again immediately after disconnect, shows the
  *Disconnected* screen after 2 s, keeps teleprompter state for 5 minutes.
* Phone: auto-reconnects to the bonded address with backoff 1 s, 2 s, 4 s … 30 s.
* After every (re)connection the phone sends `HELLO` again; in-flight
  acked messages are retried on the new connection or failed.

## 3. Handshake and version compatibility

```
phone  -> HELLO        {"proto":1,"min":1,"app":"1.0.0","t":1764400000,"tz":330}
device -> DEVICE_INFO  {"proto":1,"fw":"1.0.0","board":"esp32-wroom-32","id":"EDITH-3F2A",
                        "caps":["oled128x64","mic_i2s","mute_switch","wifi_audio","ble"],
                        "sim":false}
```

* `t` = Unix seconds, `tz` = offset minutes; the device keeps a clock from it.
* If `device.proto < phone.min` or `phone.proto < device min` the phone shows
  "Firmware update required" and only sends `HELLO`/`SYSTEM`.
* `sim:true` is reported by the virtual device and the Python simulator. The
  app labels everything from such a device as **SIMULATED**.

## 4. Message types

`→D` = phone to device, `→P` = device to phone. "ack" = sent with ACK_REQUESTED.

| Code | Name | Dir | Ack | Payload |
|------|------|-----|-----|---------|
| 0x01 | HELLO | →D | yes | see §3 |
| 0x02 | DEVICE_INFO | →P | no | see §3 |
| 0x03 | CAPS_QUERY | →D | no | `{}` → device answers DEVICE_INFO |
| 0x04 | ACK | both | never | `{"ref":msgId,"ok":true,"code":0}` |
| 0x05 | ERROR | both | no | `{"code":3,"msg":"bad payload","ref":12}` |
| 0x06 | HEARTBEAT | both | no | `{"t":1764400000}` every 5 s; link considered lost after 15 s silence |
| 0x10 | SHOW_SCREEN | →D | yes | `{"screen":"dashboard"}` switches base screen to a cached model |
| 0x11 | TEXT | →D | yes | `{"title":"EDITH","lines":["..."],"dur":0}` generic text card |
| 0x12 | DASHBOARD | →D | yes | `{"tiles":[{"icon":"cal","value":"16:30","label":"MEET"}],"footer":"NEXT: DEMO"}` (max 3 tiles) |
| 0x13 | NOTIFICATION | →D | yes | `{"app":"WA","title":"WHATSAPP - 3","lines":["From: hidden"],"dur":5000,"pri":1}` |
| 0x14 | REMINDER | →D | yes | `{"id":"r1","title":"CALL CLIENT","time":"18:00","lines":["..."],"pri":2}` |
| 0x15 | MEETING | →D | yes | `{"time":"16:30","in":"IN 2H10","title":"Website demo","sub":"Google Meet","progress":64}` |
| 0x16 | FOLLOWUPS | →D | yes | `{"items":[{"text":"Proposal revision","done":false,"urgent":true}]}` (max 3) |
| 0x17 | AI_RESPONSE | →D | yes | `{"pages":[["line","line","line"]]}` (max 8 pages × 3 lines) |
| 0x18 | VOICE_STATE | →D | yes | `{"state":"listening"\|"processing"\|"idle","text":"remind me"}` |
| 0x20 | TP_INIT | →D | yes | `{"id":"s1","total":38,"font":"small","interval":2200}` |
| 0x21 | TP_CHUNK | →D | yes | `{"id":"s1","start":0,"lines":["..."]}` (≤ 16 lines per chunk) |
| 0x22 | TP_CONTROL | →D | yes | `{"action":"play"\|"pause"\|"next"\|"prev"\|"restart"\|"speed"\|"stop","interval":1800}` |
| 0x23 | TP_STATUS | →P | no | `{"id":"s1","line":14,"playing":true,"need":32}` (`need` = first missing line index, optional) |
| 0x30 | MIC_CONFIG | →D | yes | `{"stream":true,"rate":16000,"gain":0}` |
| 0x31 | MIC_STATE | →P | no | `{"muted":false,"streaming":true,"peak":-18,"clip":false}` sent on change and every 1 s while streaming |
| 0x32 | INPUT_EVENT | →P | no | `{"event":"ptt_down"\|"ptt_up"\|"mute_on"\|"mute_off"}` |
| 0x40 | HW_STATUS | →P | no | `{"heap":182000,"minHeap":150000,"up":8040,"rssi":-58,"wifi":"connected","i2c":["0x3C"],"oled":true,"mic":true,"bat":null,"errors":0}` |
| 0x41 | DIAG_RUN | →D | yes | `{"test":"i2c_scan"\|"pixels"\|"font"\|"mirror"\|"mic_level"\|"all"}` |
| 0x42 | DIAG_RESULT | →P | no | `{"test":"i2c_scan","ok":true,"detail":"0x3C","value":60}` |
| 0x43 | LOG | →P | no | `{"lvl":"E","code":12,"msg":"I2S read failed"}` |
| 0x50 | CONFIG_SET | →D | yes | any subset of `{"brightness":0-255,"contrast":0-255,"flipH":bool,"flipV":bool,"rotation":0\|180,"notifDur":5000,"timeout":30}` |
| 0x51 | WIFI_CONFIG | →D | yes | `{"ssid":"...","pass":"...","host":"192.168.1.20","port":8787,"token":"<64 hex>"}` (BLE encrypted link only) |
| 0x52 | SYSTEM | →D | yes | `{"action":"sleep"\|"wake"\|"display_off"\|"display_on"\|"dismiss"\|"reboot"\|"factory_reset","confirm":"<code>"}` |

`factory_reset` requires `confirm` equal to the device id (e.g. `"EDITH-3F2A"`);
the app only sends it after an explicit confirmation dialog.

### Error codes

| Code | Name |
|------|------|
| 1 | E_CRC |
| 2 | E_VERSION |
| 3 | E_BAD_PAYLOAD |
| 4 | E_UNKNOWN_TYPE |
| 5 | E_TOO_LARGE |
| 6 | E_BUSY |
| 7 | E_NOT_ALLOWED (e.g. factory reset without confirm) |
| 10 | E_OLED_NOT_FOUND |
| 11 | E_I2S_INIT |
| 12 | E_MIC_NO_SIGNAL |
| 13 | E_WIFI_FAILED |

## 5. Audio stream (Wi-Fi WebSocket)

* The **phone** runs the WebSocket server (`ws://<phone-ip>:8787/audio`) on the
  local network. It is never exposed beyond the LAN and accepts one device.
* The phone generates a 32-byte random token, stores it in the Android
  Keystore-protected store, and sends it to the device in `WIFI_CONFIG` over
  the encrypted BLE link.
* Authentication:
  1. Server → device (text): `{"challenge":"<32 hex nonce>"}`
  2. Device → server (text): `{"auth":"<hex HMAC-SHA256(token, nonce)>","id":"EDITH-3F2A"}`
  3. Server verifies and replies `{"ok":true}`; on failure it closes with
     code 4401. No audio is accepted before success. A second client is
     refused with 4403.
* Audio frames (binary), PCM16 LE mono, 16 kHz, 512 samples (32 ms) per frame:

```
offset size field
0      1    magic 0xEA
1      1    version 0x01
2      1    flags bit0 CLIPPED
3      1    reserved 0
4      4    seq u32 (increments per frame; gaps = dropped frames)
8      2    sampleCount
10     2    peak (max |sample| in frame)
12     2*n  samples
```

* The device only streams while **not muted** and while the phone has enabled
  streaming (`MIC_CONFIG.stream`). With the mute switch active the I2S driver
  is stopped and nothing is sent.
* The phone keeps audio only in a rolling in-memory buffer (≤ 10 s) for wake
  word / speech recognition. Nothing is written to disk by default.

## 6. Security summary

* BLE: bonded LE Secure Connections with OLED passkey; GATT characteristics
  require encryption.
* Wi-Fi: local network only, HMAC challenge-response, one client, token
  rotated on every new `WIFI_CONFIG`.
* There are no device-control endpoints on the internet. The device never
  opens a listening socket.
