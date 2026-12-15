#include <string.h>
#include <stdio.h>
#include <string.h>
#include <math.h>
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/spi_master.h"
#include "SPIConnectionESPIDF.h"
#include "SX1272.h"

static const int MOSI_PIN = 23;
static const int MISO_PIN = 19;
static const int SCLK_PIN = 18;
static const int CS_PIN   = 5;

static int passed = 0, failed = 0;
static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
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

    SPIConnectionESPIDF connection(dev);                                   // Create SPI connection, (dev) → SPIConnectionESPIDF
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

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
