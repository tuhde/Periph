#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include <math.h>
#include "Mlx90640.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

// True when every valid pixel lies in the sensor range (-40...300 C).
static bool plausible(const float* v) {
    for (int p = 0; p < 768; p++) if (v[p] == v[p] && (v[p] < -40.0f || v[p] > 300.0f)) return false;
    return true;
}

// Number of valid (non-NaN) pixels.
static int validCount(const float* v) {
    int n = 0;
    for (int p = 0; p < 768; p++) if (v[p] == v[p]) n++;
    return n;
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    if (!device_is_ready(i2c_dev)) {
        printk("FAIL device_ready\n");
        return 1;
    }
    I2CConnectionZephyr connection(i2c_dev, Mlx90640Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

    static Mlx90640Minimal minimal(connection);
    check_true(minimal.init(), "minimal_init");
    static float frame[768];
    check_true(minimal.readFrame(frame) && plausible(frame) && validCount(frame) >= 760, "minimal_frame");
    float amb = minimal.readAmbient();
    check_true(amb > -40.0f && amb < 85.0f, "minimal_ambient");

    static Mlx90640Full sensor(connection);
    check_true(sensor.init(), "full_init");
    uint16_t control = sensor.readRegister(0x800D);
    check_true((control & 0x1000) != 0, "control_chess");
    int sp1 = sensor.readSubpage(frame);
    int n = validCount(frame);
    int sp2 = sensor.readSubpage(frame);
    check_true(sp1 >= 0 && sp2 >= 0 && sp1 != sp2, "subpages_alternate");
    check_true(n >= 380 && n <= 384, "subpage_half_valid");
    float px = sensor.readPixel(12, 16);
    check_true(px > -40.0f && px < 300.0f, "read_pixel");
    check_true(isnan(sensor.readPixel(0, 32)) && sensor.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "read_pixel_range");
    static int16_t raw[832];
    check_true(sensor.readRaw(raw) && raw[778] != 0, "read_raw");

    sensor.clearDataReady();
    check_true(!sensor.dataReady(), "data_ready_cleared");
    k_sleep(K_MSEC(1200));
    check_true(sensor.dataReady(), "data_ready_set");

    sensor.setRefreshRate(4.0f);
    check_true(sensor.getRefreshRate() == 4.0f, "refresh_rate");
    check_true(!sensor.setRefreshRate(3.0f) && sensor.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "refresh_rate_invalid");
    sensor.setResolution(19);
    check_true(sensor.getResolution() == 19, "resolution");
    check_true(sensor.readFrame(frame) && plausible(frame), "frame_19bit");
    sensor.setResolution(18);
    sensor.setSubpageMode(Mlx90640SubpageMode::SUBPAGE1);
    check_true((sensor.readRegister(0x800D) & 0x0079) == 0x0019, "subpage_mode_reg");
    sensor.clearDataReady();
    k_sleep(K_MSEC(600));
    sp1 = sensor.readSubpage(frame);
    sp2 = sensor.readSubpage(frame);
    check_true(sp1 == 1 && sp2 == 1, "subpage_repeat");
    sensor.setSubpageMode(Mlx90640SubpageMode::ALTERNATE);
    sensor.setChessMode(false);
    check_true((sensor.readRegister(0x800D) & 0x1000) == 0, "interleaved");
    sensor.setChessMode(true);

    check_true(sensor.setEmissivity(0.95f) && sensor.getEmissivity() > 0.949f && sensor.getEmissivity() < 0.951f, "emissivity_set");
    check_true(!sensor.setEmissivity(0.0f), "emissivity_range");
    sensor.setEmissivity(1.0f);
    sensor.setReflectedTemperature(20.0f);
    check_true(sensor.readFrame(frame) && plausible(frame), "reflected_frame");
    sensor.setReflectedTemperature(NAN);

    uint16_t bad[16];
    check_true(sensor.badPixels(bad, 16) <= 8, "bad_pixels_few");
    sensor.correctBadPixels(true);
    check_true(sensor.readFrame(frame) && validCount(frame) == 768, "corrected_frame_valid");
    sensor.correctBadPixels(false);

    check_true(!sensor.setI2cAddress(0x34) && sensor.lastError() == Mlx90640Minimal::Error::EEPROM_GUARD, "i2c_address_guard");
    check_true(!sensor.writeRegister(0x240C, 0x1901) && sensor.lastError() == Mlx90640Minimal::Error::PROTECTED, "write_register_eeprom");
    check_true(sensor.writeRegister(0x800D, control) && sensor.readRegister(0x800D) == control, "write_register");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
