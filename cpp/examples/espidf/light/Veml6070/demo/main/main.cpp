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
    const float RSET_KOHM = 300.0f;                                 // resistor on the RSET pin of the board
    VEML6070Full sensor(connection, connectionMsb, &ara);           // Create VEML6070 driver, (connection, connectionMsb, araConnection) → void
    sensor.init();                                                  // Clear ACK, start at 1T, () → bool

    // --- UVA monitor -----------------------------------------------------
    // Refresh time for the configured RSET
    float period = sensor.refreshTime(RSET_KOHM);                   // Refresh time, (rsetKohm) → float s
    unsigned periodMs = (unsigned)(period * 1000.0f + 0.5f);
    printf("refresh time %u ms at RSET %.0f kOhm\n", periodMs, (double)RSET_KOHM);

    // UVA steps and irradiance every refresh period for 20 s
    uint16_t steps = 0;
    for (unsigned t = 0; t < 20000; t += periodMs) {
        vTaskDelay(pdMS_TO_TICKS(periodMs));
        sensor.readUva(steps);                                      // Read UVA, (steps&) → bool
        printf("%5u steps  %.3f W/m2\n", (unsigned)steps, (double)(steps * 0.05f * 100.0f / (period * 1000.0f)));
    }
    float irradiance = 0;
    vTaskDelay(pdMS_TO_TICKS(periodMs));
    sensor.readIrradiance(irradiance, RSET_KOHM);                   // Read irradiance, (irradiance&, rsetKohm) → bool
    printf("irradiance %.3f W/m2\n", (double)irradiance);

    // Step through the integration times: the count scales with the time
    const float factors[4] = {0.5f, 1.0f, 2.0f, 4.0f};
    for (float factor : factors) {
        sensor.setIntegrationTime(factor);                          // Set integration time, (factor) → bool
        vTaskDelay(pdMS_TO_TICKS((unsigned)(2000.0f * sensor.refreshTime(RSET_KOHM))));  // discard the sample in progress
        sensor.readUva(steps);
        printf("IT %.1fT (cmd 0x%02X): %u steps\n", (double)sensor.getIntegrationTime(), (unsigned)sensor.command(), (unsigned)steps);
    }
    sensor.setIntegrationTime(1.0f);

    // Shutdown and wake
    sensor.shutdown();                                              // Enter shutdown, () → bool
    printf("shut down, cmd 0x%02X\n", (unsigned)sensor.command());  // Last command byte, () → uint8_t
    vTaskDelay(pdMS_TO_TICKS(1000));
    sensor.wake();                                                  // Leave shutdown, () → bool
    vTaskDelay(pdMS_TO_TICKS(periodMs));
    sensor.readUva(steps);
    printf("awake: %u steps\n", (unsigned)steps);

    // ACK output at 102 steps: hold a UV source near the sensor
    sensor.setAck(true, 145);                                       // Configure ACK, (enabled, thresholdSteps) → bool
    sensor.enableInterrupt(102);                                    // Enable ACK, (thresholdSteps=102) → bool
    for (int i = 0; i < 20; i++) {                                  // 10 s of explicit ARA reads
        vTaskDelay(pdMS_TO_TICKS(500));
        sensor.readUva(steps);
        printf("%5u steps  ARA %d\n", (unsigned)steps, sensor.pollInterrupt());  // Read the ARA, () → int
    }
    if (sensor.onInterrupt(onAck)) {                                // Subscribe, (callback, intPin=nullptr) → bool
        vTaskDelay(pdMS_TO_TICKS(10000));                           // 10 s of callbacks from the ACK pin
    }
    sensor.offInterrupt();                                          // Unsubscribe, () → void
    sensor.disableInterrupt();                                      // Disable ACK, () → bool
    printf("done\n");
}
