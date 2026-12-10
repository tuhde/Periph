#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "LSM6DSL.h"

static UART_HandleTypeDef huart2;
static I2C_HandleTypeDef hi2c1;

// SysTick_Handler overrides the weak default in startup_stm32f411xe.s —
// without this, HAL_GetTick()/HAL_Delay() never advance.
extern "C" void SysTick_Handler(void) {
    HAL_IncTick();
}

// Retargets printf() to USART2 (PA2/PA3), which NUCLEO-F411RE's on-board
// ST-LINK exposes as a USB virtual COM port at 115200 baud.
extern "C" int _write(int file, char* ptr, int len) {
    (void)file;
    HAL_UART_Transmit(&huart2, reinterpret_cast<uint8_t*>(ptr), static_cast<uint16_t>(len), HAL_MAX_DELAY);
    return len;
}

static void gpio_clocks_init(void) {
    __HAL_RCC_GPIOA_CLK_ENABLE();
    __HAL_RCC_GPIOB_CLK_ENABLE();
    __HAL_RCC_GPIOC_CLK_ENABLE();
}

static void uart2_init(void) {
    __HAL_RCC_USART2_CLK_ENABLE();

    GPIO_InitTypeDef gpioInit = {};
    gpioInit.Pin       = GPIO_PIN_2 | GPIO_PIN_3;  // PA2=TX, PA3=RX
    gpioInit.Mode      = GPIO_MODE_AF_PP;
    gpioInit.Pull      = GPIO_NOPULL;
    gpioInit.Speed     = GPIO_SPEED_FREQ_LOW;
    gpioInit.Alternate = GPIO_AF7_USART2;
    HAL_GPIO_Init(GPIOA, &gpioInit);

    huart2.Instance          = USART2;
    huart2.Init.BaudRate     = 115200;
    huart2.Init.WordLength   = UART_WORDLENGTH_8B;
    huart2.Init.StopBits     = UART_STOPBITS_1;
    huart2.Init.Parity       = UART_PARITY_NONE;
    huart2.Init.Mode         = UART_MODE_TX_RX;
    huart2.Init.HwFlowCtl    = UART_HWCONTROL_NONE;
    huart2.Init.OverSampling = UART_OVERSAMPLING_16;
    HAL_UART_Init(&huart2);
}

static void i2c1_init(void) {
    __HAL_RCC_I2C1_CLK_ENABLE();

    GPIO_InitTypeDef gpioInit = {};
    gpioInit.Pin       = GPIO_PIN_8 | GPIO_PIN_9;  // PB8=SCL, PB9=SDA
    gpioInit.Mode      = GPIO_MODE_AF_OD;
    gpioInit.Pull      = GPIO_PULLUP;               // internal pull-up, in case the breakout has none
    gpioInit.Speed     = GPIO_SPEED_FREQ_HIGH;
    gpioInit.Alternate = GPIO_AF4_I2C1;
    HAL_GPIO_Init(GPIOB, &gpioInit);

    hi2c1.Instance             = I2C1;
    hi2c1.Init.ClockSpeed      = 100000;
    hi2c1.Init.DutyCycle       = I2C_DUTYCYCLE_2;
    hi2c1.Init.OwnAddress1     = 0;
    hi2c1.Init.AddressingMode  = I2C_ADDRESSINGMODE_7BIT;
    hi2c1.Init.DualAddressMode = I2C_DUALADDRESS_DISABLE;
    hi2c1.Init.OwnAddress2     = 0;
    hi2c1.Init.GeneralCallMode = I2C_GENERALCALL_DISABLE;
    hi2c1.Init.NoStretchMode   = I2C_NOSTRETCH_DISABLE;
    HAL_I2C_Init(&hi2c1);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();

    I2CConnectionSTM32Cube connection(&hi2c1, 0x6A);
    LSM6DSLFull imu(connection);     // Create LSM6DSL driver, (connection) → void

    HAL_Delay(2000);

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
    HAL_Delay(200);
    uint32_t ts = imu.timestamp();                 // Read timestamp, () → uint32_t
                                                   // 24-bit counter
    imu.reset_timestamp();                         // Reset timestamp, () → void
                                                   // writes 0xAA to TIMESTAMP2_REG
    imu.set_accel_offset(0.0f, 0.0f, 0.0f);        // Set accel offsets, (x, y, z) m/s² → void
                                                   // fine weight 2^-10 g per LSB

    imu.configure_fifo(6, 4, 1, 1, 60, false, false); // Configure FIFO, (mode=6, odr=4, gyro_decimation=1, accel_decimation=1, watermark=0, stop_on_threshold=false, temperature=false) → void
                                                   // continuous mode, 104 Hz, watermark 60 words
    HAL_Delay(500);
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
    printf("accel %.2f %.2f %.2f gyro %.2f %.2f %.2f temp %.1f\r\n", ax, ay, az, gx, gy, gz, t);
    (void)rax; (void)ray; (void)raz; (void)rgx; (void)rgy; (void)rgz; (void)a; (void)g; (void)ts; (void)dx; (void)dg; (void)dt;
    (void)fifo_flags; (void)fifo_words; (void)pattern; (void)got; (void)fifo; (void)taps; (void)axes; (void)negative;
    (void)orient; (void)steps; (void)status; (void)st; (void)accel_ok; (void)gyro_ok;
    printf("Complete example done\r\n");
    while (true) {
        HAL_Delay(1000);
    }
}
