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
        printf("sent=%d received=%d len=%u\n", sent ? 1 : 0, got ? 1 : 0, (unsigned)len);
        vTaskDelay(pdMS_TO_TICKS(2000));
    }
}
