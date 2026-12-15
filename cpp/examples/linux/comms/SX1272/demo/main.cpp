#include <cstdio>
#include <cstring>
#include <cmath>
#include <time.h>
#include <unistd.h>
#include "SPIConnectionLinux.h"
#include "SX1272.h"

#ifndef TEST_SPI_BUS
#define TEST_SPI_BUS 0
#endif
#ifndef TEST_SPI_DEVICE
#define TEST_SPI_DEVICE 0
#endif

static uint32_t now_ms() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint32_t)(ts.tv_sec * 1000UL + ts.tv_nsec / 1000000L);
}

int main() {
    SPIConnectionLinux connection(TEST_SPI_BUS, TEST_SPI_DEVICE, 0, 5000000); // Create SPI connection, (bus=0, device=0, mode=0, max_speed_hz=5e6) → SPIConnectionLinux
    SX1272Full radio(connection, 868000000UL, true, nullptr);        // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nullptr) → SX1272Full
                                                                     // without a reset pin the driver waits 10 ms for the power-on reset

    radio.configure(7, 125, 5);                                      // Configure LoRa modem, (sf=7, bandwidth_khz=125, coding_rate=5, crc=true, implicit_length=0) → bool
                                                                     // SF7 / 125 kHz / 4/5 keeps the airtime low so the round trip fits in a 1 s window

    uint8_t buf[255];
    size_t len = 0;
    int lost = 0;
    const int total = 10;

    for (int n = 0; n < total; n++) {
        // Listen before talk
        if (radio.channel_active()) {                                // Channel activity detection, () → bool
            printf("[%2d] channel busy, skipping\n", n);
            lost++;
            continue;
        }

        // Send a 4-byte big-endian counter
        uint8_t tx[4] = { 0, 0, (uint8_t)(n >> 8), (uint8_t)n };
        uint32_t t0 = now_ms();
        radio.send(tx, sizeof(tx));                                  // Send packet, (data, len=1–255) → bool

        // Wait for the echo from the second node
        bool got = radio.receive(buf, len, 1000);                    // Receive single packet, (buf[255], len, timeout_ms=1000) → bool
        uint32_t t1 = now_ms();

        if (got && len == sizeof(tx) && memcmp(buf, tx, len) == 0) {
            printf("[%2d] echo=%u B  rtt=%lu ms  rssi=%.1f dBm  snr=%.1f dB\n", n, (unsigned)len, (unsigned long)(t1 - t0), radio.last_packet_rssi(), radio.last_packet_snr());
                                                                     // last_packet_rssi() → float dBm, last_packet_snr() → float dB
        } else {
            lost++;
            printf("[%2d] no echo\n", n);
        }
        usleep(200 * 1000);
    }

    printf("done: %d/%d successful, %d lost\n", total - lost, total, lost);
    return 0;
}
