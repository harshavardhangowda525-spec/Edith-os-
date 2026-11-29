#pragma once
#include <stddef.h>
#include <stdint.h>

namespace edith {
// CRC-16/CCITT-FALSE: poly 0x1021, init 0xFFFF, no reflection, no xorout. check("123456789") = 0x29B1
uint16_t crc16(const uint8_t* data, size_t len, uint16_t crc = 0xFFFF);
// CRC-32 (IEEE 802.3, reflected, init/xorout 0xFFFFFFFF). Used for render parity tests.
uint32_t crc32(const uint8_t* data, size_t len);
}  // namespace edith
