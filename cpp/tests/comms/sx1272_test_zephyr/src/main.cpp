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
    SX1272Full radio(connection, 868000000UL, true, nullptr);        // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nullptr) → SX1272Full
                                                                     // without a reset pin the driver waits 10 ms for the power-on reset

    uint8_t buf[255];
    size_t len = 0;
    check_true(radio.valid(), "init_valid");                         // Construction check, () → bool
    check_true(radio.version() == 0x22, "version");                  // Read silicon revision, () → uint8_t
    check_true(radio.configure(7, 125, 5), "configure_sf7");         // Configure LoRa modem, (sf, bandwidth_khz, coding_rate, crc=true, implicit_length=0) → bool
    check_true(radio.set_frequency(868500000UL), "set_frequency");   // Change carrier frequency, (frequency_hz) → bool
    check_true(!radio.set_frequency(100000000UL), "set_frequency_range");
    radio.standby();                                                 // Enter STANDBY mode, () → void
    const uint8_t msg[7] = { 't', 'e', 's', 't', '1', '2', '3' };
    check_true(radio.send(msg, sizeof(msg)), "send_completes");      // Send packet, (data, len) → bool
    radio.channel_active();                                          // Channel activity detection, () → bool
    check_true(!radio.timed_out(), "cad_completes");
    check_true(!radio.receive(buf, len, 100), "receive_times_out");  // Receive single packet, (buf, len, timeout_ms) → bool
    radio.sleep();                                                   // Enter SLEEP mode, () → void
    radio.standby();
    check_true(radio.version() == 0x22, "version_after_wake");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
