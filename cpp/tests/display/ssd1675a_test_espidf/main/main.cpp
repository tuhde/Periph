#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "SSD1675A.h"
#include "ssd1675a_smoke.h"

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    if (ok) { printf("PASS %s\n", label); passed++; }
    else    { printf("FAIL %s\n", label); failed++; }
}

extern "C" void app_main(void) {
    spi_bus_config_t bus_cfg = {};
    bus_cfg.mosi_io_num = static_cast<gpio_num_t>(23);
    bus_cfg.miso_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.sclk_io_num = static_cast<gpio_num_t>(18);
    bus_cfg.quadwp_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.quadhd_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.max_transfer_sz = 4092;
    spi_bus_initialize(SPI2_HOST, &bus_cfg, SPI_DMA_CH_AUTO);

    // CS# is driven by the connection so it stays low across a command and its data.
    spi_device_interface_config_t dev_cfg = {};
    dev_cfg.clock_speed_hz = 4000000;
    dev_cfg.mode = 0;
    dev_cfg.spics_io_num = -1;
    dev_cfg.queue_size = 1;
    spi_device_handle_t dev;
    spi_bus_add_device(SPI2_HOST, &dev_cfg, &dev);

    OutputPinESPIDF dc(static_cast<gpio_num_t>(17));
    OutputPinESPIDF res(static_cast<gpio_num_t>(16));
    InputPinESPIDF  busy(static_cast<gpio_num_t>(4));

    OutputPinESPIDF cs(static_cast<gpio_num_t>(5));
    DisplayConnectionESPIDF connection(dev, &cs, &dc, &res, &busy,
                                       DisplayWireMode::kSimplex, 4092, 10000);
    SSD1675AFull<DisplayConnectionESPIDF> chip(connection, 160, 296);
    ssd1675aChecks(chip, report);

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
