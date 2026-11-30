#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Veml6070.h"

#define I2C_SDA  21
#define I2C_SCL  22

static void onAck(uint8_t status) {
    printf("ACK callback %u\n", (unsigned)status);
}

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(I2C_SDA);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(I2C_SCL);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    auto addDevice = [&](uint16_t address) {
        i2c_device_config_t dev_cfg = {};
        dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
        dev_cfg.device_address = address;
        dev_cfg.scl_speed_hz = 100000;
        i2c_master_dev_handle_t dev;
        i2c_master_bus_add_device(bus, &dev_cfg, &dev);
        return dev;
    };

    I2CConnectionESPIDF connection(addDevice(0x38));
    I2CConnectionESPIDF connectionMsb(addDevice(0x39));
    I2CConnectionESPIDF ara(addDevice(0x18));
    VEML6070Full sensor(connection, connectionMsb, &ara);           // Create VEML6070 driver, (connection, connectionMsb, araConnection=nullptr) → void
                                                                    // araConnection is only needed by pollInterrupt()
    sensor.init();                                                  // Clear ACK, start at 1T, () → bool
                                                                    // writes command 0x06

    printf("refresh time %.3f s\n", (double)sensor.refreshTime(300.0f));  // Refresh time, (rsetKohm=300) → float s
                                                                    // RSET / 2.4 ms x IT factor
    vTaskDelay(pdMS_TO_TICKS(200));
    uint16_t steps = 0;
    sensor.readUva(steps);                                          // Read UVA, (steps&) → bool
                                                                    // MSB from 0x39, then LSB from 0x38
    printf("UVA %u steps\n", (unsigned)steps);
    float irradiance = 0;
    sensor.readIrradiance(irradiance, 300.0f);                      // Read irradiance, (irradiance&, rsetKohm=300) → bool
                                                                    // W/m², 0.05 W/m² per step at 100 ms refresh
    printf("irradiance %.3f W/m2\n", (double)irradiance);

    sensor.setIntegrationTime(2.0f);                                // Set integration time, (factor 0.5|1|2|4) → bool
    printf("integration time %.1f T\n", (double)sensor.getIntegrationTime());  // Get integration time, () → float
                                                                    // from the shadow command (no read-back)
    printf("command 0x%02X\n", (unsigned)sensor.command());         // Last command byte, () → uint8_t
                                                                    // 0x0A at 2T

    sensor.shutdown();                                              // Enter shutdown, () → bool
                                                                    // 1 µA, SD = 1
    sensor.wake();                                                  // Leave shutdown, () → bool
                                                                    // wait one refresh time before reading

    sensor.setAck(true, 145);                                       // Configure ACK, (enabled, thresholdSteps=102) → bool
                                                                    // threshold 102 or 145 steps
    sensor.setAck(false);

    bool subscribed = sensor.onInterrupt(onAck);                    // Subscribe, (callback, intPin=nullptr) → bool
                                                                    // false without an INT pin wired to ACK
    printf("subscribed %d\n", (int)subscribed);
    sensor.enableInterrupt(102);                                    // Enable ACK, (thresholdSteps=102) → bool
    printf("ARA %d\n", sensor.pollInterrupt());                     // Read the ARA, () → int
                                                                    // 1 if the sensor was alerting (releases ACK), -1 without ARA connection
    sensor.disableInterrupt();                                      // Disable ACK, () → bool
    sensor.offInterrupt();                                          // Unsubscribe, () → void
}
