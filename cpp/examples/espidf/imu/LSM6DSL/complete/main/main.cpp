#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "LSM6DSL.h"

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
    dev_cfg.device_address = 0x6A;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    LSM6DSLFull imu(connection);     // Create LSM6DSL driver, (connection) → void

    float ax, ay, az, gx, gy, gz;
    imu.accel(ax, ay, az);                         // Read 3-axis acceleration, (float&, float&, float&) → void m/s²
                                                   // converts raw counts at 0.061 mg/LSB (±2 g)
    imu.gyro(gx, gy, gz);                          // Read 3-axis angular rate, (float&, float&, float&) → void rad/s
                                                   // converts raw counts at 8.75 mdps/LSB (±250 dps)
    int16_t rax, ray, raz, rgx, rgy, rgz;
    imu.accel_raw(rax, ray, raz);                  // Read raw accel counts, (int16_t&, int16_t&, int16_t&) → void
                                                   // one 6-byte burst, signed 16-bit
    imu.gyro_raw(rgx, rgy, rgz);                   // Read raw gyro counts, (int16_t&, int16_t&, int16_t&) → void
                                                   // one 6-byte burst, signed 16-bit
    float a[3], g[3], t;
    imu.read_all(a, g, t);                         // Read one coherent sample, (float[3], float[3], float&) → void m/s², rad/s, °C
                                                   // one 14-byte burst of registers 0x20…0x2D
    t = imu.temperature();                         // Read die temperature, () → float °C
                                                   // 25 + raw / 256
    bool dx, dg, dt;
    imu.data_ready(dx, dg, dt);                    // Check for new data, (bool&, bool&, bool&) → void
                                                   // STATUS_REG XLDA / GDA / TDA

    imu.configure_accel(1, 5, false);              // Configure accelerometer, (full_scale=0, odr=4, low_power=false) → void
                                                   // 0=±2, 1=±4, 2=±8, 3=±16 g; odr code 5 = 208 Hz
    imu.configure_gyro(2, 5, false);               // Configure gyroscope, (full_scale=1, odr=4, low_power=false) → void
                                                   // 0=±125, 1=±250, 2=±500, 3=±1000, 4=±2000 dps
    imu.configure_accel_filters(false, false, true, 1, false, false); // Configure accel filters, (lpf1_odr_div4=false, analog_bw_400hz=false, lpf2=false, cutoff=0, high_pass=false, low_noise=false) → void
                                                   // LPF2 with HPCF 1 = ODR/100
    imu.configure_gyro_filters(true, 1, false, 0); // Configure gyro filters, (lpf1=false, bandwidth=0, high_pass=false, hp_cutoff=0) → void
                                                   // LPF1 with FTYPE 1
    imu.set_gyro_sleep(false);                     // Set gyro sleep, (enabled) → void
                                                   // CTRL4_C.SLEEP

    imu.enable_timestamp(true, false);             // Enable timestamp, (enabled=true, high_resolution=false) → void
                                                   // 6.4 ms per LSB
    vTaskDelay(pdMS_TO_TICKS(200));
    uint32_t ts = imu.timestamp();                 // Read timestamp, () → uint32_t
                                                   // 24-bit counter
    imu.reset_timestamp();                         // Reset timestamp, () → void
                                                   // writes 0xAA to TIMESTAMP2_REG
    imu.set_accel_offset(0.0f, 0.0f, 0.0f);        // Set accel offsets, (x, y, z) m/s² → void
                                                   // fine weight 2^-10 g per LSB

    imu.configure_fifo(6, 4, 1, 1, 60, false, false); // Configure FIFO, (mode=6, odr=4, gyro_decimation=1, accel_decimation=1, watermark=0, stop_on_threshold=false, temperature=false) → void
                                                   // continuous mode, 104 Hz, watermark 60 words
    vTaskDelay(pdMS_TO_TICKS(500));
    uint8_t fifo_flags = imu.fifo_status();        // Read FIFO flags, () → uint8_t
                                                   // raw FIFO_STATUS2 byte
    uint16_t fifo_words = imu.fifo_count();        // Read FIFO fill, () → uint16_t words
                                                   // DIFF_FIFO[10:0]
    uint16_t pattern = imu.fifo_pattern();         // Read FIFO pattern, () → uint16_t
                                                   // index of the next word
    uint8_t fifo[96];
    uint16_t got = imu.read_fifo(fifo, sizeof(fifo) / 2); // Drain the FIFO, (uint8_t*, uint16_t words) → uint16_t words
                                                   // one word per transaction
    imu.reset_fifo();                              // Reset the FIFO, () → void
                                                   // bypass, then the configured mode
    imu.configure_fifo(0);                         // Back to bypass, (mode=6, …) → void
                                                   // FIFO off

    imu.configure_wake_up(0.5f, 0, true);          // Configure wake-up, (threshold_g=0.5, duration=0, slope_filter=true) → void
                                                   // threshold resolution full scale / 64
    imu.configure_free_fall(312, 3);               // Configure free fall, (threshold_mg=312, duration=3) → void
                                                   // nearest of 156…500 mg
    imu.configure_tap(1.0f, 0x07, 2, 2, 3, true);  // Configure tap, (threshold_g=1.0, axes=0x07, shock=2, quiet=2, duration=3, double_tap=true) → void
                                                   // single and double tap on all axes
    uint8_t taps, axes; bool negative;
    imu.tap_status(taps, axes, negative);          // Read tap event, (uint8_t&, uint8_t&, bool&) → void
                                                   // TAP_SRC
    imu.configure_orientation(80, false);          // Configure orientation, (threshold_deg=80, four_d=false) → void
                                                   // 6D at 80 degrees
    uint8_t orient = imu.orientation();            // Read orientation, () → uint8_t
                                                   // raw D6D_SRC
    imu.configure_inactivity(1, 1);                // Configure inactivity, (mode=1, sleep_duration=1) → void
                                                   // accelerometer to 12.5 Hz when inactive
    imu.enable_basic_interrupts(true);             // Enable basic interrupts, (enabled=true) → void
                                                   // TAP_CFG.INTERRUPTS_ENABLE

    imu.configure_pedometer(16, false, 13, 6);     // Configure pedometer, (threshold=16, use_4g=false, debounce_time=13, debounce_steps=6) → void
                                                   // bank A, sensors powered down meanwhile
    imu.enable_pedometer(true);                    // Enable pedometer, (enabled=true) → void
                                                   // CTRL10_C PEDO_EN + FUNC_EN
    uint16_t steps = imu.step_count();             // Read step count, () → uint16_t
                                                   // 16-bit counter
    imu.reset_step_count();                        // Reset step count, () → void
                                                   // pulses PEDO_RST_STEP
    imu.enable_tilt(true);                         // Enable tilt detection, (enabled=true) → void
                                                   // CTRL10_C TILT_EN
    imu.configure_significant_motion(6);           // Configure significant motion, (threshold=6) → void
                                                   // bank A SM_THS
    imu.enable_significant_motion(true);           // Enable significant motion, (enabled=true) → void
                                                   // CTRL10_C SIGN_MOTION_EN
    imu.enable_pedometer(false);
    imu.enable_tilt(false);
    imu.enable_significant_motion(false);

    imu.configure_interrupt_pins(false, false, false, false, false); // Configure interrupt pads, (active_low=false, open_drain=false, latched=false, pulsed_data_ready=false, all_on_int1=false) → void
                                                   // active-high push-pull
    imu.enable_interrupt(LSM6DSLFull::SOURCE_DATA_READY_XL, 1); // Route a source, (source, pin=1) → void
                                                   // accelerometer data ready on INT1
    uint16_t status = imu.poll_interrupt();        // Poll interrupt status, () → uint16_t
                                                   // SOURCE_* bit layout
    imu.disable_interrupt(LSM6DSLFull::SOURCE_DATA_READY_XL, 1); // Remove a source, (source, pin=1) → void
                                                   // clears the routing bit
    imu.on_interrupt(nullptr);                     // Subscribe to interrupts, (void (*callback)(uint16_t)) → void
                                                   // callback receives the SOURCE_* status; needs the connection's interrupt pin
    imu.off_interrupt();                           // Unsubscribe, () → void
                                                   // stops the handler

    float st[3];
    bool accel_ok = imu.self_test_accel(st);       // Run accel self-test, (float[3]) → bool m/s²
                                                   // keep the device still; passes at 90–1700 mg per axis
    bool gyro_ok = imu.self_test_gyro(st);         // Run gyro self-test, (float[3]) → bool rad/s
                                                   // keep the device still; passes at 150–700 dps per axis
    imu.reset();                                   // Soft reset, () → void
                                                   // waits 35 ms; create a new driver to run init again
    printf("accel %.2f %.2f %.2f gyro %.2f %.2f %.2f temp %.1f\n", ax, ay, az, gx, gy, gz, t);
    (void)rax; (void)ray; (void)raz; (void)rgx; (void)rgy; (void)rgz; (void)a; (void)g; (void)ts; (void)dx; (void)dg; (void)dt;
    (void)fifo_flags; (void)fifo_words; (void)pattern; (void)got; (void)fifo; (void)taps; (void)axes; (void)negative;
    (void)orient; (void)steps; (void)status; (void)st; (void)accel_ok; (void)gyro_ok;
    printf("Complete example done\n");
    while (true) {
        vTaskDelay(pdMS_TO_TICKS(1000));
    }
}
