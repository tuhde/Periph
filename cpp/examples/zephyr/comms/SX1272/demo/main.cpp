#include <zephyr/kernel.h>
#include <string.h>
#include <math.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "SPIConnectionZephyr.h"
#include "SX1272.h"

#ifndef SX1272_SPI_NODE
#define SX1272_SPI_NODE DT_NODELABEL(spi0)
#endif
#ifndef SX1272_CS_GPIOS
#define SX1272_CS_GPIOS GPIO_DT_SPEC_GET_BY_IDX(SX1272_SPI_NODE, cs_gpios, 0)
#endif

int main(void) {
    const struct device *dev = DEVICE_DT_GET(SX1272_SPI_NODE);
    struct spi_config cfg = {
        .frequency = 5000000,
        .operation = SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_OP_MODE_MASTER,
        .slave     = 0,
        .cs        = { .gpio = SX1272_CS_GPIOS, .delay = 0 },
    };
    SPIConnectionZephyr connection(dev, cfg);                              // Create SPI connection, (dev, cfg) → SPIConnectionZephyr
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
            printk("[%2d] channel busy, skipping\n", n);
            lost++;
            continue;
        }

        // Send a 4-byte big-endian counter
        uint8_t tx[4] = { 0, 0, (uint8_t)(n >> 8), (uint8_t)n };
        uint32_t t0 = k_uptime_get_32();
        radio.send(tx, sizeof(tx));                                  // Send packet, (data, len=1–255) → bool

        // Wait for the echo from the second node
        bool got = radio.receive(buf, len, 1000);                    // Receive single packet, (buf[255], len, timeout_ms=1000) → bool
        uint32_t t1 = k_uptime_get_32();

        if (got && len == sizeof(tx) && memcmp(buf, tx, len) == 0) {
            printk("[%2d] echo=%u B  rtt=%lu ms  rssi=%d dBm  snr=%d dB\n", n, (unsigned)len, (unsigned long)(t1 - t0), (int)lroundf(radio.last_packet_rssi()), (int)lroundf(radio.last_packet_snr()));
                                                                     // last_packet_rssi() → float dBm, last_packet_snr() → float dB
        } else {
            lost++;
            printk("[%2d] no echo\n", n);
        }
        k_msleep(200);
    }

    printk("done: %d/%d successful, %d lost\n", total - lost, total, lost);
    return 0;
}
