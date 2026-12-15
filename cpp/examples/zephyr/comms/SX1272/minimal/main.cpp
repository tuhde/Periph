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

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *dev = DEVICE_DT_GET(SX1272_SPI_NODE);
    struct spi_config cfg = {
        .frequency = 5000000,
        .operation = SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_OP_MODE_MASTER,
        .slave     = 0,
        .cs        = { .gpio = SX1272_CS_GPIOS, .delay = 0 },
    };
    SPIConnectionZephyr connection(dev, cfg);                              // Create SPI connection, (dev, cfg) → SPIConnectionZephyr
    SX1272Minimal radio(connection, 868000000UL);                    // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true) → SX1272Minimal
                                                                     // SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST; check radio.valid() after construction

    uint8_t buf[255];
    size_t len = 0;
    const uint8_t msg[5] = { 'h', 'e', 'l', 'l', 'o' };

    for (int i = 0; i < 3; i++) {
        bool sent = radio.send(msg, sizeof(msg));                    // Send packet, (data, len=1–255) → bool
                                                                     // false on an invalid length or a TX timeout; STDBY → fill FIFO → TX → wait TxDone → STDBY
        bool got = radio.receive(buf, len, 2000);                    // Receive single packet, (buf[255], len, timeout_ms=2000) → bool
                                                                     // false on timeout or a payload CRC error; len = payload length
        printk("sent=%d received=%d len=%u\n", sent ? 1 : 0, got ? 1 : 0, (unsigned)len);
        k_msleep(2000);
    }
    return 0;
}
