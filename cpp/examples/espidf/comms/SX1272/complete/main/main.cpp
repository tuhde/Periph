#include <string.h>
#include <stdio.h>
#include <string.h>
#include <math.h>
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/spi_master.h"
#include "driver/gpio.h"
#include "SPIConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "SX1272.h"

static const int MOSI_PIN = 23;
static const int MISO_PIN = 19;
static const int SCLK_PIN = 18;
static const int CS_PIN   = 5;
static const int RESET_PIN = 17;
static const int DIO0_PIN  = 4;

static int passed = 0, failed = 0;
static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void on_irq(uint8_t status) {
    (void)status;     // keep short: no I/O beyond reading registers (see SX1272Full::SOURCE_*)
}

extern "C" void app_main(void) {
    spi_bus_config_t bus_cfg = {};
    bus_cfg.mosi_io_num   = MOSI_PIN;
    bus_cfg.miso_io_num   = MISO_PIN;
    bus_cfg.sclk_io_num   = SCLK_PIN;
    bus_cfg.quadwp_io_num = -1;
    bus_cfg.quadhd_io_num = -1;
    spi_bus_initialize(SPI2_HOST, &bus_cfg, SPI_DMA_CH_AUTO);

    spi_device_interface_config_t dev_cfg = {};
    dev_cfg.mode            = 0;
    dev_cfg.clock_speed_hz  = 5000000;
    dev_cfg.spics_io_num    = CS_PIN;
    dev_cfg.queue_size      = 1;
    spi_device_handle_t dev;
    spi_bus_add_device(SPI2_HOST, &dev_cfg, &dev);

    OutputPinESPIDF reset_pin((gpio_num_t)RESET_PIN);                      // Create RESET pin, (gpio_num_t=17) — active high
    InputPinESPIDF  dio0_pin((gpio_num_t)DIO0_PIN);                        // Create DIO0 pin, (gpio_num_t=4)
    SPIConnectionESPIDF connection(dev, 0x80, 0, &dio0_pin);               // Create SPI connection, (dev, readBit=0x80, multiByteBit=0, intPin=&dio0_pin) → SPIConnectionESPIDF
    SX1272Full radio(connection, 868000000UL, true, &reset_pin);     // Construct and initialise the SX1272, (connection, frequency_hz=860e6–1020e6, pa_boost=true, reset_pin=nullptr) → SX1272Full
                                                                     // RESET is active high; the driver pulses it for 1 ms, then waits 5 ms

    uint8_t buf[255];
    size_t len = 0;

    bool valid = radio.valid();                                      // Construction check, () → bool — wrong RegVersion or frequency out of range gives false
    uint8_t ver = radio.version();                                   // Read silicon revision, () → uint8_t — 0x22 for SX1272 and SX1273
    printf("valid=%d version=0x%02X\n", valid ? 1 : 0, (unsigned)ver);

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
    printf("time on air (10 B): %.1f ms\n", toa * 1000.0f);
    bool busy = radio.channel_active();                              // Channel activity detection, () → bool — true if a LoRa preamble is on the channel
                                                                     // false and timed_out() == true if CadDone never arrived

    const uint8_t msg[12] = { 'h', 'e', 'l', 'l', 'o', ' ', 's', 'x', '1', '2', '7', '2' };
    if (!busy) radio.send(msg, sizeof(msg));                         // Send packet, (data, len=1–255) → bool
    bool got = radio.receive(buf, len, 2000, true);                  // Receive single packet, (buf[255], len, timeout_ms=2000, use_interrupt=false) → bool
                                                                     // use_interrupt waits on the DIO0 level of connection.intPin()
    if (got) {
    printf("packet len=%u rssi=%.1f dBm snr=%.1f dB\n", (unsigned)len, radio.last_packet_rssi(), radio.last_packet_snr());
                                                                     // last_packet_rssi() → float dBm, last_packet_snr() → float dB (0.25 dB steps)
    }

    radio.on_interrupt(on_irq);                                      // Subscribe to DIO0, (callback(uint8_t status)) → void — rising edge on connection.intPin()
                                                                     // the callback gets the RegIrqFlags value; test it against SX1272Full::SOURCE_*
    radio.receive_continuous();                                      // Enter continuous receive, () → bool
    for (int i = 0; i < 100; i++) {
        if (radio.read_packet(buf, len)) {                           // Fetch continuous-mode packet, (buf[255], len) → bool
            printf("got %u bytes\n", (unsigned)len);
        }
        float level = radio.rssi();                                  // Current channel RSSI, () → float dBm
        (void)level;
        vTaskDelay(pdMS_TO_TICKS(100));
    }
    radio.off_interrupt();                                           // Unsubscribe, () → void
    uint8_t pending = radio.poll_interrupt();                        // Read and clear RegIrqFlags, () → uint8_t — SOURCE_* bits
    (void)pending;
    radio.stop_receive();                                            // Return to STDBY, () → void

    radio.sleep();                                                   // Enter SLEEP mode, () → void — lowest power; FIFO contents are lost
    vTaskDelay(pdMS_TO_TICKS(250));
    radio.standby();                                                 // Enter STANDBY mode, () → void
    radio.reset();                                                   // Pulse RESET and re-run init, () → bool — restores all defaults; false without a reset pin
}
