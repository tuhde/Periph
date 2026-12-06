#include <driver/i2c_master.h>
#include <I2CConnectionESPIDF.h>
#include <FXAS21002C.h>
#include <esp_log.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <math.h>

#include <math.h>
#include <stdint.h>

#define LOG(fmt, ...) ESP_LOGI(TAG, fmt, ##__VA_ARGS__)
#define SLEEP_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms) ? pdMS_TO_TICKS(ms) : 1)
#define NOW_MS() ((uint32_t)(xTaskGetTickCount() * portTICK_PERIOD_MS))

static const char* TAG = "fxas21002c_demo";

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

    // --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
    // 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
    // hand rotation; LPF code 0 keeps the widest bandwidth.
    gyro.configure(200.0f, 500, 0, false);                       // Configure ADC, (odrHz, fullScaleDps, bandwidth 0-2, doubleRange) -> bool

    // --- Calibrate the zero-rate offset (keep the device still) ---
    // Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
    LOG("Calibrating, keep the device stationary...");
    float sumX = 0, sumY = 0, sumZ = 0;
    for (int i = 0; i < 200; i++) {
        while (!gyro.dataReady()) SLEEP_MS(1);                   // Check data ready, () -> bool
        float x, y, z;
        gyro.gyro(x, y, z);                                      // Read angular rate, () -> rad/s
        sumX += x; sumY += y; sumZ += z;
    }
    float offX = sumX / 200, offY = sumY / 200, offZ = sumZ / 200;
    LOG("offsets: x=%.5f y=%.5f z=%.5f rad/s", (double)offX, (double)offY, (double)offZ);

    // --- Integrate yaw for 10 s, flag shakes ---
    // Accumulate the offset-corrected z rate over the measured step time and print
    // the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
    float yaw = 0.0f;
    uint32_t last = NOW_MS();
    uint32_t nextPrint = last + 1000;
    uint32_t end = last + 10000;
    while ((int32_t)(end - last) > 0) {
        if (gyro.dataReady()) {
            float x, y, z;
            gyro.gyro(x, y, z);
            uint32_t now = NOW_MS();
            yaw += (z - offZ) * (float)(now - last) * 1e-3f;
            last = now;
            if (sqrtf(x * x + y * y + z * z) > 3.0f) LOG("SHAKE");
            if ((int32_t)(now - nextPrint) >= 0) {
                LOG("yaw = %.3f rad", (double)yaw);
                nextPrint += 1000;
            }
        } else {
            SLEEP_MS(1);
        }
    }

    // --- Rate-threshold events ---
    // Trigger at 100 dps on all axes with a 5-sample debounce and report the events
    // through pollInterrupt for 5 s.
    gyro.setRateThreshold(100.0f, 7, 5, true, false);            // Set rate threshold, (thresholdDps, axes mask, count, latch, clearOnBelow) -> void
    gyro.enableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD, 1); // Enable interrupt source, (source, pin 1/2) -> bool
    uint32_t until = NOW_MS() + 5000;
    while ((int32_t)(until - NOW_MS()) > 0) {
        if (gyro.pollInterrupt() & FXAS21002CFull::SOURCE_RATE_THRESHOLD) { // Read interrupt sources, () -> uint8_t
            LOG("rate threshold event: RT_SRC=0x%02X", gyro.readRateThreshold()); // Read RT_SRC (clears latch), () -> uint8_t
        }
        SLEEP_MS(50);
    }
    gyro.disableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD); // Disable interrupt source, (source) -> bool

    // --- Temperature and self-test ---
    // The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
    LOG("temperature: %d degC", (int)gyro.temperature());        // Read temperature, () -> int8_t degC
    int16_t sx, sy, sz;
    gyro.selfTest(sx, sy, sz);                                   // Run self-test, () -> count deltas
    LOG("self-test deltas: x=%d y=%d z=%d", sx, sy, sz);

    // --- Drain the FIFO in circular mode ---
    // Let the FIFO fill for 100 ms, then read everything it holds.
    gyro.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 0);              // Configure FIFO, (mode, watermark 0-32) -> bool
    SLEEP_MS(100);
    static float fifo[32 * 3];
    LOG("FIFO holds %u samples", (unsigned)gyro.fifoCount());    // Read FIFO sample count, () -> uint8_t
    LOG("drained %u samples", (unsigned)gyro.readFifo(fifo, 32)); // Drain the FIFO, (buffer, maxSamples) -> size_t, rad/s
    gyro.setFifo(FXAS21002CFull::FIFO_OFF, 0);
}
