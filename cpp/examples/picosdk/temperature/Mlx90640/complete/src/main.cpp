#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include <math.h>
#include "Mlx90640.h"
#include "OutputPinPicoSDK.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) sleep_ms(ms)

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

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, Mlx90640Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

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
    return 0;
}
