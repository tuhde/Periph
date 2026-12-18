#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "hardware/i2c.h"
#include "I2CConnectionPicoSDK.h"
#include "MPU9255.h"

int main(void) {
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);

    I2CConnectionPicoSDK connection(i2c0, 0x68);
    I2CConnectionPicoSDK magConnection(i2c0, 0x0C);  // AK8963, same bus, reached via I²C bypass
    MPU9255Full imu(connection, magConnection);

    stdio_init_all();
    sleep_ms(2000);

    float ax, ay, az, gx, gy, gz;
    imu.accel(ax, ay, az);                            // Read 3-axis acceleration, (float&, float&, float&) → void m/s²
                                                         // converts raw accel register to m/s² (16384 LSB/g at ±2g)
    imu.gyro(gx, gy, gz);                             // Read 3-axis angular rate, (float&, float&, float&) → void rad/s
                                                         // converts raw gyro register to rad/s (131.0 LSB/(°/s) at ±250dps)

    imu.configure_gyro(1);                            // Configure gyro range, (full_scale=0) → void
                                                         // sets GYRO_FS_SEL: 0=±250, 1=±500, 2=±1000, 3=±2000 dps
    imu.configure_accel(1);                           // Configure accel range, (full_scale=0) → void
                                                         // sets ACCEL_FS_SEL: 0=±2g, 1=±4g, 2=±8g, 3=±16g
    imu.configure_dlpf(3, 3);                         // Configure DLPF bandwidth, (gyro_dlpf=3, accel_dlpf=3) → void
                                                         // sets DLPF_CFG/A_DLPFCFG: 0=256/460Hz … 6=5/10Hz (gyro/accel BW)
    imu.configure_sample_rate(4);                     // Configure sample rate, (divider=4) → void
                                                         // sets SMPLRT_DIV: output rate = 1kHz / (1 + divider)

    float t = imu.temperature();                      // Read die temperature, () → float °C
                                                         // converts raw temp register: raw/333.87 + 21.0

    imu.enable_mag(16, 6);                            // Initialize magnetometer, (bits=16, mode=6) → void
    printf("mag enabled: %d\n", (int)imu.mag_enabled());  // Check whether the magnetometer is enabled, () → bool
                                                         // reads ASA calibration, sets 16-bit 100 Hz continuous mode
    float mx, my, mz;
    imu.mag(mx, my, mz);                              // Read 3-axis magnetic field, (float&, float&, float&) → void µT
                                                         // applies factory ASA calibration and sensitivity scaling

    int16_t rax, ray, raz, rgx, rgy, rgz, rmx, rmy, rmz;
    imu.accel_raw(rax, ray, raz);                     // Read raw accel values, (int16_t&, int16_t&, int16_t&) → void
                                                         // returns raw 16-bit signed accelerometer register values
    imu.gyro_raw(rgx, rgy, rgz);                      // Read raw gyro values, (int16_t&, int16_t&, int16_t&) → void
                                                         // returns raw 16-bit signed gyroscope register values
    imu.mag_raw(rmx, rmy, rmz);                       // Read raw mag values, (int16_t&, int16_t&, int16_t&) → void
                                                         // returns raw 16-bit signed magnetometer register values

    bool ready = imu.data_ready();                    // Check data ready flag, () → bool
                                                         // reads RAW_DATA_RDY_INT bit from INT_STATUS register

    imu.set_sleep(true);                              // Enter sleep mode, (sleep=true) → void
                                                         // sets SLEEP bit in PWR_MGMT_1
    sleep_ms(10);
    imu.set_sleep(false);                             // Wake from sleep, (sleep=true) → void
                                                         // clears SLEEP bit in PWR_MGMT_1

    imu.reset_fifo();                                 // Reset FIFO buffer, () → void
                                                         // sets FIFO_RST bit in USER_CTRL to clear the buffer
    imu.enable_fifo(true, true);                      // Enable FIFO sources, (gyro=true, accel=true, temp=false) → void
                                                         // configures FIFO_EN and sets FIFO_EN bit in USER_CTRL
    sleep_ms(50);
    uint16_t count = imu.fifo_count();                // Read FIFO byte count, () → uint16_t
                                                         // reads FIFO_COUNTH/L: number of bytes available
    uint8_t data[256];
    uint16_t read = imu.read_fifo(data, 256);         // Read FIFO data, (uint8_t*, uint16_t) → uint16_t
                                                         // reads all available bytes from FIFO_R_W register
    imu.reset_fifo();                                 // Reset FIFO buffer, () → void
                                                         // sets FIFO_RST bit in USER_CTRL to clear the buffer

    imu.configure_wake_on_motion(64, 31.25f);         // Configure wake-on-motion, (threshold_mg=64, odr_hz=31.25) → void
                                                         // disables gyro, arms hardware motion detection at 31.25 Hz
    bool motion = imu.motion_detected();              // Check motion detected, () → bool
                                                         // reads WOM_INT bit from INT_STATUS register (clears on read)

    printf("Complete example done\n");
    (void)t; (void)mx; (void)my; (void)mz; (void)ready; (void)motion;
    (void)count; (void)read;
    return 0;
}