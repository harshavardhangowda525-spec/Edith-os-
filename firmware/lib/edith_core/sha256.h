#pragma once
// Minimal portable SHA-256 / HMAC-SHA256 (FIPS 180-4, RFC 2104) used for Wi-Fi audio auth.
#include <stddef.h>
#include <stdint.h>

namespace edith {
void sha256(const uint8_t* data, size_t len, uint8_t out[32]);
void hmacSha256(const uint8_t* key, size_t keyLen, const uint8_t* msg, size_t msgLen, uint8_t out[32]);
// Writes 64 lowercase hex chars + NUL into out (capacity >= 65).
void toHex(const uint8_t* data, size_t len, char* out);
// Parses hex into out; returns bytes written or -1 on invalid input.
int fromHex(const char* hex, uint8_t* out, size_t cap);
}  // namespace edith
