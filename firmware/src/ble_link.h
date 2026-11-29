#pragma once
#include <Arduino.h>

#include "display_models.h"
#include "protocol.h"

// BLE GATT peripheral (NimBLE). Received frames are queued from the BLE host task and drained
// in loop(); sending fragments a JSON payload to the negotiated MTU.
class BleLink {
 public:
  static const size_t MAX_FRAME = 256;
  struct RxFrame {
    uint16_t len;
    uint8_t data[MAX_FRAME];
  };
  void begin(const char* name);
  bool connected() const;
  bool popFrame(RxFrame& out);
  // Sends a message; returns false if not connected or encoding failed.
  bool send(uint8_t type, const char* json, size_t len, bool ack, uint16_t* outId = nullptr);
  bool sendWithId(uint8_t type, uint16_t msgId, const char* json, size_t len, bool ack);
  int rssi() const;
  uint16_t mtu() const;
  // Pairing UI hooks
  bool pairingRequested(uint32_t& passkey);
  bool takeConnectEvent(bool& isConnect);
  void disconnect();
  void deleteBonds();
  const char* name() const { return name_; }

 private:
  char name_[16] = {0};
  edith::MsgIdGen ids_;
};

extern BleLink ble;
