#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include <math.h>
#include "Mlx90640.h"
#include "OutputPinESPIDF.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) vTaskDelay(pdMS_TO_TICKS(ms))

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

static const bool WRITE_EEPROM = false;  // set true to program a new I²C address (limited EEPROM write cycles)

// Minimum, maximum and hotspot index of the valid pixels.
static void stats(const float* frame, float& lo, float& hi, int& hot) {
    lo = 1e9f; hi = -1e9f; hot = 0;
    for (int p = 0; p < 768; p++) {
        float t = frame[p];
        if (t != t) continue;
        if (t < lo) lo = t;
        if (t > hi) { hi = t; hot = p; }
    }
}

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = Mlx90640Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev, nullptr, nullptr, 2);

    static Mlx90640Full sensor(connection);                  // Create MLX90640 Full driver, (connection with 2-byte register address)
    sensor.init();                                           // Read the EEPROM calibration, () → bool
                                                             // waits 80 ms + one refresh period, 832 EEPROM words
    static float frame[Mlx90640Minimal::PIXELS];
    static int16_t raw[Mlx90640Minimal::RAM_WORDS];
    char a[16], b[16];
    float lo, hi;
    int hot;

    sensor.readFrame(frame);                                 // Read frame, (float[768]) → bool
                                                             // two subpages, NAN for failed pixels
    stats(frame, lo, hi, hot);
    P("frame min %s C  max %s C\n", fmt3(a, sizeof(a), lo), fmt3(b, sizeof(b), hi));
    P("ambient %s C\n", fmt3(a, sizeof(a), sensor.readAmbient()));  // Read ambient, () → float °C
                                                             // Ta from a new subpage
    int sp = sensor.readSubpage(frame);                      // Read subpage, (float[768]) → int subpage
                                                             // only that subpage's chess pixels are valid
    P("subpage %d\n", sp);
    P("pixel (12,16) %s C\n", fmt3(a, sizeof(a), sensor.readPixel(12, 16)));  // Read pixel, (row, column) → float °C
                                                             // from the latest frame
    sensor.readRaw(raw);                                     // Read raw RAM, (int16_t[832]) → bool
                                                             // 0x0400–0x073F
    P("raw VDDpix %d PTAT %d\n", raw[810], raw[800]);
    P("data ready %d\n", sensor.dataReady());              // Read new_data, () → bool
                                                             // status register bit 3
    sensor.clearDataReady();                                 // Clear new_data, () → bool

    sensor.setRefreshRate(4.0f);                             // Set refresh rate, (hertz) → bool
                                                             // 0.5–64 Hz per subpage
    P("refresh rate %s Hz\n", fmt3(a, sizeof(a), sensor.getRefreshRate()));  // Read refresh rate, () → float Hz
    sensor.setResolution(19);                                // Set ADC resolution, (bits) → bool
                                                             // 16–19, corrected in the calculation
    P("resolution %u bit\n", sensor.getResolution());      // Read ADC resolution, () → uint8_t bits
    sensor.setResolution(18);                                // Set ADC resolution, (bits) → bool
    sensor.setChessMode(false);                              // Set reading pattern, (chess) → bool
                                                             // interleaved: offset correction, lower accuracy
    sensor.setChessMode(true);                               // Set reading pattern, (chess) → bool
    sensor.setSubpageMode(Mlx90640SubpageMode::SUBPAGE0);    // Set subpage mode, (mode) → bool
                                                             // ALTERNATE, SUBPAGE0, SUBPAGE1
    sensor.setSubpageMode(Mlx90640SubpageMode::ALTERNATE);   // Set subpage mode, (mode) → bool

    sensor.setEmissivity(0.95f);                             // Set emissivity, (epsilon) → bool
                                                             // 0.1–1.0, driver-side only
    P("emissivity %s\n", fmt3(a, sizeof(a), sensor.getEmissivity()));  // Read emissivity, () → float
    sensor.setReflectedTemperature(20.0f);                   // Set reflected temperature, (celsius) → void
                                                             // NAN = Ta − 8 °C
    sensor.setReflectedTemperature(NAN);                     // Set reflected temperature, (celsius) → void
    sensor.setEmissivity(1.0f);                              // Set emissivity, (epsilon) → bool

    uint16_t bad[8];
    uint16_t nBad = sensor.badPixels(bad, 8);                // List bad pixels, (out, capacity) → uint16_t count
                                                             // frame indices: failed (0x0000) or outlier
    P("bad pixels %u\n", nBad);
    sensor.correctBadPixels(true);                           // Enable bad-pixel correction, (on) → void
                                                             // mean of the valid neighbours in readFrame
    sensor.readFrame(frame);                                 // Read frame, (float[768]) → bool
    sensor.correctBadPixels(false);                          // Enable bad-pixel correction, (on) → void

    sensor.stepMeasurement();                                // Start step measurement, () → bool
                                                             // sets start_of_measurement in 0x8000

    uint16_t control = sensor.readRegister(0x800D);          // Read register, (address) → uint16_t
                                                             // control register 1
    P("control register 1 0x%04X\n", control);
    sensor.writeRegister(0x800D, control);                   // Write register, (address, value) → bool
                                                             // EEPROM region 0x2400–0x273F refused
    if (WRITE_EEPROM) {
        sensor.setI2cAddress(0x34, true);                    // Program I²C address, (address, allowEepromWrite) → bool
                                                             // erase + write 0x240F, active after power cycle
    }
}
