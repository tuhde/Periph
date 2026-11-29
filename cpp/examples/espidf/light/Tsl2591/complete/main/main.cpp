#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Tsl2591.h"

static void onTsl2591Interrupt(uint8_t status) {
    printf("interrupt 0x%02X\n", status);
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
    bool ok = sensor.init();                            // Check ID, medium gain, 100 ms, wait for AVALID, () → bool
    // ERR_ID if ID ≠ 0x50, ERR_TIMEOUT if AVALID does not come up
    int id = sensor.deviceId();                         // Read the ID register, () → int
    // 0x50 for the TSL2591 / TSL25911; -1 on a bus error
    printf("init %d id 0x%02X\n", (int)ok, id);
    float lx = sensor.read();                           // Read illuminance, () → float lux
    // NAN with lastError() = ERR_SATURATED on a saturated channel
    printf("lux %.2f error %d\n", (double)lx, sensor.lastError());  // Error of the last operation, () → int
    lx = sensor.readLux();                              // Read illuminance, () → float lux
    // same as read()
    uint16_t ch0 = 0, ch1 = 0;
    sensor.readRaw(ch0, ch1);                           // Read both channels, (ch0&, ch1&) → bool
    // one block read at 0xB4: ch0 visible+IR, ch1 IR
    printf("ch0 %u ch1 %u\n", (unsigned)ch0, (unsigned)ch1);
    float calc = sensor.luxFromRaw(ch0, ch1, Tsl2591Minimal::GAIN_MEDIUM, Tsl2591Minimal::ATIME_100MS);  // Lux from counts, (ch0, ch1, gain, atime) → float lux
    // pure computation of the ams formula, no bus access
    float calc2 = Tsl2591Minimal::calculateLux(ch0, ch1, Tsl2591Minimal::GAIN_MEDIUM, Tsl2591Minimal::ATIME_100MS);  // Lux from counts, (ch0, ch1, gain, atime) → float lux
    // static form of luxFromRaw()
    printf("calculated %.2f %.2f lx\n", (double)calc, (double)calc2);
    printf("full scale %u\n", (unsigned)Tsl2591Minimal::saturationCount(Tsl2591Minimal::ATIME_100MS));  // Full-scale count, (atime) → uint16_t
    // 36863 at 100 ms, 65535 at 200 ms and longer

    sensor.setGain(Tsl2591Minimal::GAIN_HIGH);          // Set ADC gain, (gain GAIN_LOW…GAIN_MAX) → bool
    // ≈ 428×; restarts the integration
    sensor.setIntegrationTime(Tsl2591Minimal::ATIME_300MS);  // Set integration time, (atime 0–5) → bool
    // 300 ms; restarts the integration
    printf("gain 0x%02X atime %d\n", sensor.getGain(), sensor.getIntegrationTime());  // Current settings, () → uint8_t
    // GAIN_LOW 0x00 … GAIN_MAX 0x30; ATIME_100MS 0 … ATIME_600MS 5
    printf("integration %.1f s\n", (double)sensor.integrationTime());  // Integration time, () → float s
    // (ATIME + 1) × 0.1
    int gain = sensor.autoGain();                       // Auto-gain, (minCount=100, maxCount=30000) → int
    // steps the gain until ch0 lies within the limits; -1 on a bus error
    printf("auto gain 0x%02X\n", gain);
    sensor.setIntegrationTime(Tsl2591Minimal::ATIME_100MS);

    bool valid = sensor.dataValid();                    // Integration complete, () → bool
    // STATUS.AVALID
    Tsl2591Full::Status st = sensor.status();           // Decoded status, () → Status
    // avalid, aint, npintr
    printf("valid %d avalid %d aint %d npintr %d\n", (int)valid, (int)st.avalid, (int)st.aint, (int)st.npintr);

    sensor.setThresholds(100, 20000);                   // Set persist window, (low, high counts, noPersist=false) → bool
    // AILT/AIHT, compared with channel 0
    sensor.setThresholds(50, 30000, true);              // Set no-persist window, (low, high, noPersist=true) → bool
    // NPAILT/NPAIHT, bypasses the persist filter
    sensor.setPersistence(3);                           // Persist filter, (cycles 0–60) → bool
    // 3 consecutive out-of-range cycles raise AINT
    sensor.setSleepAfterInterrupt(false);               // Sleep after interrupt, (enabled) → bool
    // ENABLE.SAI: power down after an interrupt cycle
    sensor.enableInterrupt(Tsl2591Minimal::SOURCE_ALS); // Enable interrupt source, (source) → bool
    // ENABLE.AIEN drives INT on AINT
    sensor.forceInterrupt();                            // Force an interrupt, () → bool
    // special function 0xE4 sets AINT and NPINTR
    uint8_t pending = sensor.pollInterrupt();           // Pending sources, () → uint8_t
    // reads STATUS and clears what it reports
    printf("pending 0x%02X\n", pending);
    sensor.clearInterrupt(false, true);                 // Clear interrupts, (noPersist=false, both=false) → bool
    // 0xE6 ALS, 0xEA no-persist, 0xE7 both
    sensor.onInterrupt(onTsl2591Interrupt);             // Subscribe, (callback(status), intPin=nullptr) → void
    // falling edge on INT; without a pin call service()
    for (int i = 0; i < 20; i++) {
        sensor.service();                               // Poll and deliver, () → void
        // calls the callback when pollInterrupt() reports a source
        vTaskDelay(pdMS_TO_TICKS(500));
    }
    sensor.offInterrupt();                              // Unsubscribe, () → void
    sensor.disableInterrupt(Tsl2591Minimal::SOURCE_ALS | Tsl2591Minimal::SOURCE_NO_PERSIST);  // Disable interrupt sources, (source) → bool
    // clears ENABLE.AIEN / NPIEN

    sensor.disable();                                   // Power down, () → bool
    // ENABLE.PON = AEN = 0
    sensor.enable();                                    // Power up, () → bool
    // ENABLE.PON | AEN; first data after one integration
    sensor.setGain(Tsl2591Minimal::GAIN_LOW);
    sensor.reset();                                     // Reset the chip, () → bool
    // CONFIG.SRESET, then the Minimal defaults again
    printf("after reset %.2f lx\n", (double)sensor.read());
}
