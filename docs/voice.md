# Voice: wake word and speech recognition

## Evaluation: wake word on the ESP32
Rejected for V1. Espressif's WakeNet custom words require ESP32-S3 (vector instructions, PSRAM); the
ESP32-WROOM-32 has no PSRAM and "EDITH" is not a stock WakeNet word. A hand-built keyword model would need a
training dataset we do not have. **No custom EDITH wake-word model exists in this repository.**

## What is implemented
1. The glasses stream 16 kHz PCM over authenticated Wi-Fi WebSocket only while not muted and only when the
   phone enables streaming.
2. On the phone, Vosk (offline, free) runs a grammar-restricted recognizer `["edith", "hey edith", "[unk]"]`
   - keyword spotting with a general model. Expect false triggers/misses; tune by speaking clearly.
3. After the wake word, a full Vosk recognizer captures the command (end of utterance or 8 s).
4. The command engine parses it deterministically; unknown questions go to the optional AI provider.
5. **Push-to-talk:** hold the orb in the Voice screen (no wake word needed). The default source is the glasses
   mic; "Use phone microphone (development only)" switches to the phone mic for testing before hardware.

## Privacy
Samples are processed as they arrive and discarded; nothing is written to disk. Transcripts are kept in the
command history (deletable in Settings > Privacy). With the mute switch open the ESP32 stops the I2S driver.

## Bluetooth audio
Raw 16 kHz/16-bit audio is 32 KB/s. BLE GATT on ESP32 + a budget Android phone typically sustains far less
once connection intervals and control traffic are accounted for, so V1 streams audio over Wi-Fi. This is an
estimate - BLE throughput has **not** been measured on the actual hardware yet.
