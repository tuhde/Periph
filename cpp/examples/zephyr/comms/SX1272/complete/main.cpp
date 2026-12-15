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

    uint8_t buf[255];
    size_t len = 0;

    bool valid = radio.valid();                                      // Construction check, () → bool — wrong RegVersion or frequency out of range gives false
    uint8_t ver = radio.version();                                   // Read silicon revision, () → uint8_t — 0x22 for SX1272 and SX1273
    printk("valid=%d version=0x%02X\n", valid ? 1 : 0, (unsigned)ver);

    radio.configure(9, 125, 5, true, 0);                             // Configure LoRa modem, (sf=6–12, bandwidth_khz=125|250|500, coding_rate=5–8, crc=true, implicit_length=0) → bool
                                                                     // implicit_length > 0 selects implicit header with that payload length; SF6 requires it
    radio.set_frequency(868100000UL);                                // Change carrier frequency, (frequency_hz=860e6–1020e6) → bool
    radio.set_tx_power(14);                                          // Set TX power, (power_dbm) → void — keeps the current pin
                                                                     // PA_BOOST +2…+17 dBm (or +20 dBm high power, duty cycle at most 1 %), RFO -1…+14 dBm
    radio.set_tx_power(14, true);                                    // Set TX power, (power_dbm, pa_boost) → void — true = PA_BOOST, false = RFO
    radio.set_preamble_length(8);                                    // Set preamble length, (symbols=6–65535) → bool
    radio.set_sync_word(0x12);                                       // Set sync word, (sync_word) → void — 0x12 private network, 0x34 LoRaWAN
    radio.set_invert_iq(false, false);                               // Invert I/Q, (rx=false, tx=false) → void

    float toa = radio.time_on_air(10);                               // Time on air, (length) → float s — for the current settings
    printk("time on air (10 B): %d ms\n", (int)lroundf(toa * 1000.0f));
    bool busy = radio.channel_active();                              // Channel activity detection, () → bool — true if a LoRa preamble is on the channel
                                                                     // false and timed_out() == true if CadDone never arrived

    const uint8_t msg[12] = { 'h', 'e', 'l', 'l', 'o', ' ', 's', 'x', '1', '2', '7', '2' };
    if (!busy) radio.send(msg, sizeof(msg));                         // Send packet, (data, len=1–255) → bool
    bool got = radio.receive(buf, len, 2000);                        // Receive single packet, (buf[255], len, timeout_ms=2000) → bool
    if (got) {
    printk("packet len=%u rssi=%d dBm snr=%d dB\n", (unsigned)len, (int)lroundf(radio.last_packet_rssi()), (int)lroundf(radio.last_packet_snr()));
                                                                     // last_packet_rssi() → float dBm, last_packet_snr() → float dB (0.25 dB steps)
    }

    radio.receive_continuous();                                      // Enter continuous receive, () → bool
    for (int i = 0; i < 100; i++) {
        if (radio.read_packet(buf, len)) {                           // Fetch continuous-mode packet, (buf[255], len) → bool
            printk("got %u bytes\n", (unsigned)len);
        }
        float level = radio.rssi();                                  // Current channel RSSI, () → float dBm
        (void)level;
        k_msleep(100);
    }
    uint8_t pending = radio.poll_interrupt();                        // Read and clear RegIrqFlags, () → uint8_t — SOURCE_* bits
    (void)pending;
    radio.stop_receive();                                            // Return to STDBY, () → void

    radio.sleep();                                                   // Enter SLEEP mode, () → void — lowest power; FIFO contents are lost
    k_msleep(250);
    radio.standby();                                                 // Enter STANDBY mode, () → void
    radio.reset();                                                   // Pulse RESET and re-run init, () → bool — restores all defaults; false without a reset pin
    return 0;
}
