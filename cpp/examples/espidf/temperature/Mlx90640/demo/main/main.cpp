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

    static float frame[Mlx90640Minimal::PIXELS];
    static int16_t raw[Mlx90640Minimal::RAM_WORDS];
    static const char BANDS[] = " .:-=+*#";
    char a[16], b[16];
    float lo, hi;
    int hot;

    // --- Camera setup: 4 Hz per subpage, defaults otherwise ---
    sensor.setRefreshRate(4.0f);                             // Set refresh rate, (hertz) → bool
    P("refresh %s Hz, %u bit\n", fmt3(a, sizeof(a), sensor.getRefreshRate()), sensor.getResolution());  // Read refresh rate, () → float Hz; Read ADC resolution, () → uint8_t bits
    uint16_t bad[8];
    uint16_t nBad = sensor.badPixels(bad, 8);                // List bad pixels, (out, capacity) → uint16_t count
    for (uint16_t k = 0; k < nBad && k < 8; k++) P("bad pixel %u\n", bad[k]);
    sensor.correctBadPixels(true);                           // Enable bad-pixel correction, (on) → void

    // --- Thermal camera: one frame per second for 20 s ---
    for (int i = 0; i < 20; ++i) {
        if (!sensor.readFrame(frame)) continue;              // Read frame, (float[768]) → bool
        stats(frame, lo, hi, hot);
        float span = hi - lo > 0 ? hi - lo : 1.0f;
        char line[33];
        for (int r = 0; r < 24; r++) {
            for (int c = 0; c < 32; c++) {
                float t = frame[r * 32 + c];
                int band = t != t ? -1 : (int)((t - lo) / span * 8);
                line[c] = band < 0 ? '?' : BANDS[band > 7 ? 7 : band];
            }
            line[32] = 0;
            P("%s\n", line);
        }
        P("min %s C  max %s C  hotspot row %d column %d\n", fmt3(a, sizeof(a), lo), fmt3(b, sizeof(b), hi), hot / 32, hot % 32);
        P("ambient %s C\n", fmt3(a, sizeof(a), sensor.readAmbient()));  // Read ambient, () → float °C
        DELAY(500);
    }

    // --- Emissivity: 1.0 → 0.95 raises the computed temperatures ---
    float centre = sensor.readPixel(12, 16);                 // Read pixel, (row, column) → float °C
    sensor.setEmissivity(0.95f);                             // Set emissivity, (epsilon) → bool
    sensor.setReflectedTemperature(NAN);                     // Set reflected temperature, (celsius) → void (NAN = Ta − 8 °C)
    sensor.readFrame(frame);                                 // Read frame, (float[768]) → bool
    P("centre: eps 1.0 %s C, eps %s %s C\n", fmt3(a, sizeof(a), centre), fmt3(b, sizeof(b), sensor.getEmissivity()),
      fmt3(a, sizeof(a), sensor.readPixel(12, 16)));        // Read emissivity, () → float; Read pixel, (row, column) → float °C
    sensor.setEmissivity(1.0f);                              // Set emissivity, (epsilon) → bool

    // --- 16-bit resolution and subpage 0 only ---
    sensor.setResolution(16);                                // Set ADC resolution, (bits) → bool
    sensor.setSubpageMode(Mlx90640SubpageMode::SUBPAGE0);    // Set subpage mode, (mode) → bool
    sensor.clearDataReady();                                 // Clear new_data, () → bool
    while (!sensor.dataReady()) DELAY(10);                   // Read new_data, () → bool
    int sp = sensor.readSubpage(frame);                      // Read subpage, (float[768]) → int subpage
    P("subpage %d at 16 bit: centre %s C\n", sp, fmt3(a, sizeof(a), frame[12 * 32 + 16]));
    sensor.readRaw(raw);                                     // Read raw RAM, (int16_t[832]) → bool
    P("raw Ta_PTAT %d VDDpix %d\n", raw[800], raw[810]);

    // --- Step mode trigger and raw register access ---
    sensor.stepMeasurement();                                // Start step measurement, () → bool
    P("status 0x%04X\n", sensor.readRegister(0x8000));     // Read register, (address) → uint16_t

    // --- Restore the defaults: chess pattern, alternating subpages, 18 bit, 2 Hz ---
    sensor.setChessMode(true);                               // Set reading pattern, (chess) → bool
    sensor.setSubpageMode(Mlx90640SubpageMode::ALTERNATE);   // Set subpage mode, (mode) → bool
    sensor.setResolution(18);                                // Set ADC resolution, (bits) → bool
    uint16_t control = sensor.readRegister(0x800D);          // Read register, (address) → uint16_t
    sensor.writeRegister(0x800D, (uint16_t)((control & ~0x0380) | (2 << 7)));  // Write register, (address, value) → bool
    P("restored %s Hz\n", fmt3(a, sizeof(a), sensor.getRefreshRate()));  // Read refresh rate, () → float Hz

    // --- Skipped: writes the EEPROM (about 10 write cycles) ---
    // sensor.setI2cAddress(0x34, true);                     // Program I²C address, (address, allowEepromWrite) → bool
}
