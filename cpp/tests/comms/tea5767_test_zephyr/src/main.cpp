#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "TEA5767.h"

#ifndef TEA5767_I2C_NODE
#define TEA5767_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef TEA5767_ADDR
#define TEA5767_ADDR 0x60
#endif

#define OUT printk
#define DELAY_MS(ms) k_msleep(ms)


static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { OUT("PASS %s\n", label); passed++; }
    else      { OUT("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(TEA5767_I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, TEA5767_ADDR);
    TEA5767Full fm(connection, 100.0f);

    check_true(fm.is_ready(), "is_ready after init");
    float f = fm.frequency();
    check_true(f > 99.9f && f < 100.1f, "frequency near 100.0 MHz");

    check_true(fm.set_frequency(97.5f), "set_frequency accepts 97.5 MHz");
    f = fm.frequency();
    check_true(f > 97.4f && f < 97.6f, "set_frequency: frequency near 97.5 MHz");
    check_true(!fm.set_frequency(120.0f), "set_frequency rejects 120 MHz");

    TEA5767Status s = fm.read_status();
    check_true(s.signal_level <= 15, "signal_level in range");
    check_true(s.if_counter <= 127, "if_counter in range");

    fm.mute(true);
    fm.mute(false);
    f = fm.frequency();
    check_true(f > 97.4f && f < 97.6f, "mute/unmute keeps frequency");

    float found = 0.0f;
    bool ok = fm.seek(true, found);
    f = fm.frequency();
    check_true(!ok || (f > found - 0.06f && f < found + 0.06f), "seek: frequency matches chip");

    check_true(fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, false,
                            TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID),
               "configure: low-side injection");
    fm.set_frequency(100.0f);
    f = fm.frequency();
    check_true(f > 99.9f && f < 100.1f, "low-side injection: frequency near 100.0 MHz");
    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);

    fm.standby(true);
    DELAY_MS(10);
    fm.standby(false);
    check_true(fm.is_ready(), "after standby cycle: is_ready");

    OUT("===DONE: %d passed, %d failed===\n", passed, failed);
    return 0;
}
