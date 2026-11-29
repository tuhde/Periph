#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Vcnl4200.h"

static void show(const char* label, long value) {
    printf("%s %ld\n", label, value);
}
static void showf(const char* label, float value) {
    printf("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    vTaskDelay(pdMS_TO_TICKS(ms));
}
static void onFlags(uint8_t flags) {
    printf("interrupt 0x%02X\n", flags);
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
    dev_cfg.device_address = Vcnl4200Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    Vcnl4200Full sensor(connection);                    // Create VCNL4200 Full driver, (connection)
    sensor.init();                                      // Check ID 0x1058, power on ALS 50 ms and PS 16 bit, () → bool
    show("id", sensor.deviceId());                      // Read the ID register, () → uint16_t
    show("als it ms", sensor.getAlsIntegrationTime());  // ALS integration time, () → uint16_t ms

    /* Live readings: move a hand towards the sensor. The proximity count rises
       as more IRED light is reflected; the lux value follows the room light. */
    for (int i = 0; i < 50; i++) {
        show("proximity", sensor.readProximity());      // Read proximity, () → uint16_t counts
        showf("lux", sensor.readLux());                 // Read ambient light, () → float lux
        show("white", sensor.readWhite());              // Read raw white channel, () → uint16_t counts
        show("als", sensor.readAls());                  // Read raw ALS, () → uint16_t counts
        waitMs(200);
    }

    /* Calibrate the cancellation: with nothing in front of the sensor the count
       is cross talk from the cover glass; subtracting it makes "no target" read
       close to 0. */
    show("remove any object in front of the sensor", 3);
    waitMs(3000);
    uint32_t sum = 0;
    for (int i = 0; i < 8; i++) sum += sensor.readProximity();
    sensor.setPsCancellation((uint16_t)(sum / 8));      // Cancellation, (level 0–65535) → bool
    show("cancellation", sum / 8);

    /* Close/away window: above the high threshold the PS reports "close", below
       the low threshold "away". Persistence 2 ignores single noisy samples and
       smart persistence keeps the response fast. The ALS window reports a
       change of the room light. */
    sensor.setPsThresholds(300, 1000);                  // PS window, (low away, high close) → bool
    uint16_t low = 0, high = 0;
    sensor.getPsThresholds(low, high);                  // PS window, (low&, high&) → bool
    show("ps low", low);
    show("ps high", high);
    sensor.setPsPersistence(2);                         // PS persistence, (count 1–4) → bool
    sensor.setPsSmartPersistence(true);                 // Smart persistence, (on) → bool
    sensor.setPsSunlight(true, true);                   // Sunlight, (cancel, doubleImmunity, capability1_5x, outputFF) → bool
    uint16_t als = sensor.readAls();
    sensor.setAlsThresholds(als / 2, als > 32767 ? 65535 : als * 2);  // ALS window, (low, high counts) → bool
    sensor.getAlsThresholds(low, high);                 // ALS window, (low&, high&) → bool
    show("als low", low);
    show("als high", high);
    sensor.setAlsPersistence(4);                        // ALS persistence, (count 1/2/4/8) → bool
    sensor.setAlsInterruptChannel(false);               // ALS interrupt channel, (white) → bool
    sensor.status();                                    // Interrupt flags, () → uint8_t (clears stale flags)
    sensor.enableInterrupt(Vcnl4200Minimal::SOURCE_PS_CLOSE | Vcnl4200Minimal::SOURCE_PS_AWAY | Vcnl4200Minimal::SOURCE_ALS_HIGH | Vcnl4200Minimal::SOURCE_ALS_LOW);  // Enable sources, (source) → bool
    sensor.onInterrupt(onFlags);                        // Subscribe, (callback(flags), intPin=nullptr) → void
    show("wave a hand in front of the sensor, seconds", 15);
    for (int i = 0; i < 150; i++) {
        sensor.service();                               // Poll and deliver, () → void
        waitMs(100);
    }
    sensor.offInterrupt();                              // Unsubscribe, () → void
    show("pending", sensor.pollInterrupt());            // Pending flags, () → uint8_t
    sensor.disableInterrupt(Vcnl4200Minimal::SOURCE_PS_CLOSE | Vcnl4200Minimal::SOURCE_PS_AWAY | Vcnl4200Minimal::SOURCE_ALS_HIGH | Vcnl4200Minimal::SOURCE_ALS_LOW);  // Disable sources, (source) → bool

    /* ALS integration times: longer integration gives finer resolution but a
       smaller range (1573 lx at 50 ms down to 197 lx at 400 ms). */
    static const uint16_t times[4] = { 50, 100, 200, 400 };
    for (int i = 0; i < 4; i++) {
        sensor.setAlsIntegrationTime(times[i]);         // ALS integration time, (milliseconds) → bool
        waitMs(times[i] * 2);
        show("it ms", times[i]);
        showf("lx/count", Vcnl4200Minimal::alsSensitivity(times[i]));  // ALS resolution, (milliseconds) → float lx/count
        showf("range lx", Vcnl4200Minimal::alsMaxRange(times[i]));  // ALS range, (milliseconds) → float lx
        showf("lux", sensor.readLux());
    }
    sensor.setAlsIntegrationTime(50);

    /* PS resolution and IRED current: 12-bit output saturates at 4095; a higher
       IRED current reaches further but costs current (average = pulse current ×
       duty ratio). */
    static const uint8_t currents[8] = { 50, 75, 100, 120, 140, 160, 180, 200 };
    for (uint8_t bits = 12; bits <= 16; bits += 4) {
        sensor.setPsResolution(bits);                   // PS resolution, (bits 12/16) → bool
        for (int i = 0; i < 8; i++) {
            sensor.setLedCurrent(currents[i]);          // IRED current, (milliamperes) → bool
            waitMs(50);
            show("bits", bits);
            show("mA", currents[i]);
            show("proximity", sensor.readProximity());
        }
    }
    sensor.setLedCurrent(50);
    sensor.setPsDuty(320);                              // IRED duty, (ratio 160/320/640/1280) → bool
    sensor.setPsIntegrationTime(1.5f);                  // PS integration time, (t) → bool
    sensor.setPsMultiPulse(2);                          // Multi-pulse, (count 1/2/4/8) → bool

    /* Active force: the PS stays in standby and measures only when triggered,
       the lowest-power way to sample proximity. */
    sensor.setPsActiveForce(true);                      // Active-force mode, (on) → bool
    for (int i = 0; i < 5; i++) {
        show("triggered", sensor.triggerPs());          // One PS measurement, () → uint16_t counts
        waitMs(500);
    }
    sensor.setPsActiveForce(false);

    /* Logic output: INT follows the close/away state directly, e.g. to gate a
       backlight without the microcontroller. */
    sensor.setPsLogicOutput(true);                      // Logic-output mode, (on) → bool
    waitMs(5000);
    sensor.setPsLogicOutput(false);

    /* Shut down: both sensors stop measuring; the IRED is off. */
    sensor.psDisable();                                 // PS off, () → bool
    sensor.alsDisable();                                // ALS off, () → bool
    sensor.psEnable();                                  // PS on, () → bool
    sensor.alsEnable();                                 // ALS on, () → bool
    sensor.psDisable();
    sensor.alsDisable();
    show("shut down", 1);
}
