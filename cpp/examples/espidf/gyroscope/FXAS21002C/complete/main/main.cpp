#include <driver/i2c_master.h>
#include <I2CConnectionESPIDF.h>
#include <FXAS21002C.h>
#include <esp_log.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>

#include <math.h>
#include <stdint.h>

#define LOG(fmt, ...) ESP_LOGI(TAG, fmt, ##__VA_ARGS__)
#define SLEEP_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms) ? pdMS_TO_TICKS(ms) : 1)
#define NOW_MS() ((uint32_t)(xTaskGetTickCount() * portTICK_PERIOD_MS))

static const char* TAG = "fxas21002c_complete";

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
    dev_cfg.device_address = 0x20;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF conn(dev);
    FXAS21002CFull gyro(conn);

    gyro.configure(200.0f, 500, 0, false);                       // Configure ADC, (odrHz, fullScaleDps, bandwidth 0-2, doubleRange) -> bool
    // sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

    gyro.setHighPass(true, 1);                                   // Set high-pass filter, (enable, cutoff 0-3) -> bool
    // enables the HPF with cutoff code 1

    gyro.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 16);             // Configure FIFO, (mode FIFO_OFF/FIFO_CIRCULAR/FIFO_STOP, watermark 0-32) -> bool
    // circular buffer with a watermark flag at 16 samples

    gyro.setRateThreshold(100.0f, 7, 5, true, false);            // Set rate threshold, (thresholdDps, axes mask, count, latch, clearOnBelow) -> void
    // flags |rate| above 100 dps on any axis for 5 samples, latched

    gyro.setInterruptPin(false, false);                          // Set INT pin electrical mode, (activeHigh, openDrain) -> void
    // INT pins active-low push-pull

    gyro.enableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD, 1); // Enable interrupt source, (source, pin 1/2) -> bool
    // routes the rate-threshold event to INT1

    gyro.setWrapToOne(false);                                    // Set auto-increment wrap, (enable) -> void
    // register pointer wraps to STATUS after OUT_Z_LSB

    LOG("WHO_AM_I: 0x%02X", gyro.whoAmI());                      // Read WHO_AM_I, () -> uint8_t
    // returns 0xD7

    LOG("temperature: %d degC", (int)gyro.temperature());        // Read temperature, () -> int8_t degC
    LOG("status: 0x%02X", gyro.readStatus());                    // Read DR_STATUS, () -> uint8_t

    static float fifo[32 * 3];
    while (true) {
        if (gyro.dataReady()) {                                  // Check data ready, () -> bool
            float x, y, z;
            gyro.gyro(x, y, z);                                  // Read angular rate, () -> rad/s
            float dx, dy, dz;
            gyro.gyroDps(dx, dy, dz);                            // Read angular rate, () -> deg/s
            int16_t rx, ry, rz;
            gyro.gyroRaw(rx, ry, rz);                            // Read raw counts, () -> int16_t x3
            LOG("rad/s=(%.3f,%.3f,%.3f) dps=(%.1f,%.1f,%.1f) raw=(%d,%d,%d)",
                (double)x, (double)y, (double)z, (double)dx, (double)dy, (double)dz, rx, ry, rz);
            if (gyro.fifoCount() >= 16) {                        // Read FIFO sample count, () -> uint8_t
                size_t n = gyro.readFifo(fifo, 32);              // Drain the FIFO, (buffer, maxSamples) -> size_t, rad/s
                LOG("FIFO: %u samples", (unsigned)n);
            }
            uint8_t flags = gyro.pollInterrupt();                // Read interrupt sources, () -> uint8_t
            if (flags & FXAS21002CFull::SOURCE_RATE_THRESHOLD) {
                LOG("rate threshold: 0x%02X", gyro.readRateThreshold()); // Read RT_SRC (clears latch), () -> uint8_t
            }
        }
        SLEEP_MS(10);
    }
}
