#include <stdio.h>
#include <string.h>
#include <math.h>
#include <string.h>
#include "pico/stdlib.h"
#include <hardware/spi.h>
#include "SPIConnectionPicoSDK.h"
#include "SX1272.h"

static const uint MOSI_PIN = 19;
static const uint MISO_PIN = 16;
static const uint SCLK_PIN = 18;
static const uint CS_PIN   = 5;

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 5000000);
    gpio_set_function(MOSI_PIN, GPIO_FUNC_SPI);
    gpio_set_function(MISO_PIN, GPIO_FUNC_SPI);
    gpio_set_function(SCLK_PIN, GPIO_FUNC_SPI);

    SPIConnectionPicoSDK connection(spi0, CS_PIN);                         // Create SPI connection, (spi0, cs_pin=5) → SPIConnectionPicoSDK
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
        uint32_t t0 = to_ms_since_boot(get_absolute_time());
        radio.send(tx, sizeof(tx));                                  // Send packet, (data, len=1–255) → bool

        // Wait for the echo from the second node
        bool got = radio.receive(buf, len, 1000);                    // Receive single packet, (buf[255], len, timeout_ms=1000) → bool
        uint32_t t1 = to_ms_since_boot(get_absolute_time());

        if (got && len == sizeof(tx) && memcmp(buf, tx, len) == 0) {
            printf("[%2d] echo=%u B  rtt=%lu ms  rssi=%.1f dBm  snr=%.1f dB\n", n, (unsigned)len, (unsigned long)(t1 - t0), radio.last_packet_rssi(), radio.last_packet_snr());
                                                                     // last_packet_rssi() → float dBm, last_packet_snr() → float dB
        } else {
            lost++;
            printf("[%2d] no echo\n", n);
        }
        sleep_ms(200);
    }

    printf("done: %d/%d successful, %d lost\n", total - lost, total, lost);
    return 0;
}
