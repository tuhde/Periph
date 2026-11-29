#include <math.h>
#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Tsl2591.h"

static volatile uint8_t g_interrupt = 0;

static void onTsl2591Interrupt(uint8_t status) {
    g_interrupt = status;
}

static const char* gainName(uint8_t gain) {
    switch (gain) {
        case Tsl2591Minimal::GAIN_LOW: return "low";
        case Tsl2591Minimal::GAIN_MEDIUM: return "medium";
        case Tsl2591Minimal::GAIN_HIGH: return "high";
        default: return "max";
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
    dev_cfg.device_address = Tsl2591Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    Tsl2591Full sensor(connection);                     // Create TSL2591 Full driver, (connection)
    sensor.init();                                      // Check ID, medium gain, 100 ms, wait for AVALID, () → bool
    printf("ID 0x%02X\n", sensor.deviceId());                // Read the ID register, () → int

    // --- Light meter at the default medium gain ---
    // Medium gain and 100 ms suit indoor light; both channels are read in one
    // block so the pair always belongs to the same integration.
    uint16_t ch0 = 0, ch1 = 0;
    for (int i = 0; i < 15; i++) {
        sensor.readRaw(ch0, ch1);                       // Read both channels, (ch0&, ch1&) → bool
        float lx = sensor.read();                       // Read illuminance, () → float lux
        printf("ch0 %u ch1 %u %.2f lx\n", (unsigned)ch0, (unsigned)ch1, (double)lx);
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Auto-gain: cover and uncover the sensor ---
    // The gain steps up in darkness and down in bright light until channel 0
    // lies between 100 and 30 000 counts.
    for (int i = 0; i < 10; i++) {
        int gain = sensor.autoGain();                   // Auto-gain, (minCount=100, maxCount=30000) → int
        printf("gain %s %.1f s %.2f lx\n", gainName((uint8_t)gain), (double)sensor.integrationTime(), (double)sensor.readLux());  // Integration time, () → float s
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Compare the lux estimate across settings on a constant light ---
    // Every gain/integration pair should give about the same lux; saturated
    // settings are reported instead of a meaningless value.
    const uint8_t atimes[3] = { Tsl2591Minimal::ATIME_100MS, Tsl2591Minimal::ATIME_200MS, Tsl2591Minimal::ATIME_400MS };
    const uint8_t gains[4] = { Tsl2591Minimal::GAIN_LOW, Tsl2591Minimal::GAIN_MEDIUM, Tsl2591Minimal::GAIN_HIGH, Tsl2591Minimal::GAIN_MAX };
    for (int a = 0; a < 3; a++) {
        sensor.setIntegrationTime(atimes[a]);           // Set integration time, (atime 0–5) → bool
        for (int g = 0; g < 4; g++) {
            sensor.setGain(gains[g]);                   // Set ADC gain, (gain) → bool
            sensor.readRaw(ch0, ch1);                   // Read both channels, (ch0&, ch1&) → bool
            float lx = sensor.readLux();                // Read illuminance, () → float lux
            if (sensor.lastError() == Tsl2591Minimal::ERR_SATURATED) {
                printf("%d ms %s saturated\n", (sensor.getIntegrationTime() + 1) * 100, gainName(sensor.getGain()));  // Current settings, () → uint8_t
            } else {
                float calc = sensor.luxFromRaw(ch0, ch1, gains[g], atimes[a]);  // Lux from counts, (ch0, ch1, gain, atime) → float lux
                printf("%d ms %s %.2f lx (formula %.2f)\n", (atimes[a] + 1) * 100, gainName(gains[g]), (double)lx, (double)calc);
            }
        }
    }
    sensor.setIntegrationTime(Tsl2591Minimal::ATIME_100MS);
    sensor.setGain(Tsl2591Minimal::GAIN_MEDIUM);

    // --- Alarm: report the lux whenever the window is left ---
    // A window of ±50 % around the current channel-0 count with persistence 3
    // ignores short flickers; cover the sensor to trigger it.
    sensor.readRaw(ch0, ch1);
    uint16_t low = (uint16_t)(ch0 / 2);
    uint16_t high = (uint16_t)(ch0 * 3UL / 2 > 65535UL ? 65535UL : ch0 * 3UL / 2);
    sensor.setThresholds(low, high);                    // Set persist window, (low, high, noPersist=false) → bool
    sensor.setPersistence(3);                           // Persist filter, (cycles 0–60) → bool
    sensor.clearInterrupt(false, true);                 // Clear interrupts, (noPersist=false, both=false) → bool
    sensor.enableInterrupt(Tsl2591Minimal::SOURCE_ALS); // Enable interrupt source, (source) → bool
    sensor.onInterrupt(onTsl2591Interrupt);             // Subscribe, (callback(status), intPin=nullptr) → void
    printf("cover the sensor now\n");
    for (int i = 0; i < 100; i++) {
        sensor.service();                               // Poll and deliver, () → void
        if (g_interrupt) {
            g_interrupt = 0;
            printf("left window: %.2f lx\n", (double)sensor.readLux());
        }
        vTaskDelay(pdMS_TO_TICKS(100));
    }
    sensor.offInterrupt();                              // Unsubscribe, () → void
    for (int i = 0; i < 5; i++) {
        printf("pending 0x%02X\n", sensor.pollInterrupt());  // Pending sources, () → uint8_t
        vTaskDelay(pdMS_TO_TICKS(1000));
    }
    sensor.disableInterrupt(Tsl2591Minimal::SOURCE_ALS);  // Disable interrupt source, (source) → bool

    // --- No-persist interrupt ---
    // The no-persist window fires after a single integration outside it.
    sensor.setThresholds(low, high, true);              // Set no-persist window, (low, high, noPersist=true) → bool
    sensor.enableInterrupt(Tsl2591Minimal::SOURCE_NO_PERSIST);  // Enable interrupt source, (source) → bool
    printf("cover the sensor briefly\n");
    for (int i = 0; i < 5; i++) {
        printf("no-persist pending %d\n", (int)sensor.status().npintr);  // Decoded status, () → Status
        vTaskDelay(pdMS_TO_TICKS(1000));
    }
    sensor.clearInterrupt(true);                        // Clear interrupts, (noPersist=false, both=false) → bool
    sensor.disableInterrupt(Tsl2591Minimal::SOURCE_NO_PERSIST);  // Disable interrupt source, (source) → bool

    // --- Forced interrupt and sleep-after-interrupt ---
    // 0xE4 sets both interrupt flags by software; with SAI set the chip powers
    // down after an interrupt cycle until the interrupt is cleared.
    sensor.forceInterrupt();                            // Force an interrupt, () → bool
    Tsl2591Full::Status st = sensor.status();           // Decoded status, () → Status
    printf("forced aint %d npintr %d\n", (int)st.aint, (int)st.npintr);
    sensor.clearInterrupt(false, true);                 // Clear interrupts, (noPersist=false, both=false) → bool
    sensor.setSleepAfterInterrupt(true);                // Sleep after interrupt, (enabled) → bool
    sensor.setSleepAfterInterrupt(false);               // Sleep after interrupt, (enabled) → bool

    // --- Power control and reset ---
    // disable() powers the chip down; enable() restarts conversion and the first
    // reading waits one integration. reset() restores the Minimal defaults.
    sensor.disable();                                   // Power down, () → bool
    printf("valid after disable %d\n", (int)sensor.dataValid());  // Integration complete, () → bool
    sensor.enable();                                    // Power up, () → bool
    printf("%.2f lx\n", (double)sensor.read());              // Read illuminance, () → float lux
    sensor.reset();                                     // Reset the chip, () → bool
    printf("after reset gain %s atime %d\n", gainName(sensor.getGain()), sensor.getIntegrationTime());  // Current settings, () → uint8_t
}
