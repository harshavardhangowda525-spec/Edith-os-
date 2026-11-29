#include "ble_link.h"

#include <NimBLEDevice.h>
#include <freertos/queue.h>

BleLink ble;

static const char* SERVICE_UUID = "e3d10001-6a4b-4f2e-9c1a-0d17e5a10001";
static const char* RX_UUID = "e3d10002-6a4b-4f2e-9c1a-0d17e5a10001";
static const char* TX_UUID = "e3d10003-6a4b-4f2e-9c1a-0d17e5a10001";

static NimBLEServer* server = nullptr;
static NimBLECharacteristic* txChar = nullptr;
static QueueHandle_t rxQueue = nullptr;
static volatile bool isConnected = false;
static volatile uint16_t connHandle = 0xFFFF;
static volatile uint16_t peerMtu = 23;
static volatile bool pairingPending = false;
static volatile uint32_t pendingPasskey = 0;
static volatile int connectEvent = 0;  // 1 connect, -1 disconnect

class ServerCb : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, ble_gap_conn_desc* desc) override {
    connHandle = desc->conn_handle;
    isConnected = true;
    connectEvent = 1;
    peerMtu = s->getPeerMTU(desc->conn_handle);
  }
  void onDisconnect(NimBLEServer*) override {
    isConnected = false;
    connHandle = 0xFFFF;
    connectEvent = -1;
    NimBLEDevice::startAdvertising();
  }
  void onMTUChange(uint16_t mtu, ble_gap_conn_desc*) override { peerMtu = mtu; }
  uint32_t onPassKeyRequest() override {
    uint32_t key = 100000 + (esp_random() % 900000);
    pendingPasskey = key;
    pairingPending = true;
    return key;
  }
  void onAuthenticationComplete(ble_gap_conn_desc* desc) override {
    if (!desc->sec_state.encrypted) NimBLEDevice::getServer()->disconnect(desc->conn_handle);
  }
  bool onConfirmPIN(uint32_t) override { return true; }
};

class RxCb : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c) override {
    NimBLEAttValue v = c->getValue();
    if (v.length() == 0 || v.length() > BleLink::MAX_FRAME) return;
    BleLink::RxFrame f;
    f.len = (uint16_t)v.length();
    memcpy(f.data, v.data(), v.length());
    xQueueSend(rxQueue, &f, 0);
  }
};

void BleLink::begin(const char* name) {
  edith::copyStr(name_, name, sizeof(name_));
  rxQueue = xQueueCreate(16, sizeof(RxFrame));
  NimBLEDevice::init(name_);
  NimBLEDevice::setMTU(247);
  NimBLEDevice::setPower(ESP_PWR_LVL_P6);
  // Bonding + MITM + LE Secure Connections; the passkey is shown on the OLED.
  NimBLEDevice::setSecurityAuth(true, true, true);
  NimBLEDevice::setSecurityIOCap(BLE_HS_IO_DISPLAY_ONLY);
  server = NimBLEDevice::createServer();
  server->setCallbacks(new ServerCb());
  NimBLEService* svc = server->createService(SERVICE_UUID);
  NimBLECharacteristic* rx = svc->createCharacteristic(
      RX_UUID, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR | NIMBLE_PROPERTY::WRITE_ENC | NIMBLE_PROPERTY::WRITE_AUTHEN);
  rx->setCallbacks(new RxCb());
  txChar = svc->createCharacteristic(
      TX_UUID, NIMBLE_PROPERTY::NOTIFY | NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::READ_ENC | NIMBLE_PROPERTY::READ_AUTHEN);
  svc->start();
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->addServiceUUID(SERVICE_UUID);
  adv->setScanResponse(true);
  adv->start();
}

bool BleLink::connected() const { return isConnected; }

bool BleLink::popFrame(RxFrame& out) { return rxQueue && xQueueReceive(rxQueue, &out, 0) == pdTRUE; }

uint16_t BleLink::mtu() const { return peerMtu; }

int BleLink::rssi() const {
  if (!isConnected) return 0;
  int8_t r = 0;
  if (ble_gap_conn_rssi(connHandle, &r) != 0) return 0;
  return r;
}

static void notifySink(const uint8_t* frame, size_t len, void*) {
  txChar->setValue(frame, len);
  txChar->notify();
}

bool BleLink::sendWithId(uint8_t type, uint16_t msgId, const char* json, size_t len, bool ack) {
  if (!isConnected || !txChar) return false;
  size_t maxFrame = peerMtu > 3 ? peerMtu - 3 : 20;
  if (maxFrame > MAX_FRAME) maxFrame = MAX_FRAME;
  return edith::fragmentMessage(type, msgId, (const uint8_t*)json, len, maxFrame, ack, notifySink, nullptr) > 0;
}

bool BleLink::send(uint8_t type, const char* json, size_t len, bool ack, uint16_t* outId) {
  uint16_t id = ids_.next();
  if (outId) *outId = id;
  return sendWithId(type, id, json, len, ack);
}

bool BleLink::pairingRequested(uint32_t& passkey) {
  if (!pairingPending) return false;
  pairingPending = false;
  passkey = pendingPasskey;
  return true;
}

bool BleLink::takeConnectEvent(bool& isConnect) {
  int e = connectEvent;
  if (!e) return false;
  connectEvent = 0;
  isConnect = e > 0;
  return true;
}

void BleLink::disconnect() {
  if (isConnected && server) server->disconnect(connHandle);
}

void BleLink::deleteBonds() { NimBLEDevice::deleteAllBonds(); }
