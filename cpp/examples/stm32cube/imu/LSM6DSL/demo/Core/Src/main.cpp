#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include <math.h>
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

    // --- Built-in self-tests ---
    // The self-tests need the board lying still; the sensors return to their
    // previous configuration afterwards.
    float st[3];
    bool accel_ok = imu.self_test_accel(st);       // Run accel self-test, (float[3]) → bool m/s²
    printf("accel self-test: %s\r\n", accel_ok ? "PASS" : "FAIL");
    bool gyro_ok = imu.self_test_gyro(st);         // Run gyro self-test, (float[3]) → bool rad/s
    printf("gyro self-test: %s\r\n", gyro_ok ? "PASS" : "FAIL");

    // --- Configure ±4 g / ±500 dps at 416 Hz ---
    // 416 Hz suits tap detection; the gyroscope LPF1 keeps the noise
    // bandwidth down and the timestamp counts in 6.4 ms steps.
    imu.configure_accel(1, 6);                     // Configure accelerometer, (full_scale=0, odr=4, low_power=false) → void
    imu.configure_gyro(2, 6);                      // Configure gyroscope, (full_scale=1, odr=4, low_power=false) → void
    imu.configure_gyro_filters(true, 1);           // Configure gyro filters, (lpf1=false, bandwidth=0, high_pass=false, hp_cutoff=0) → void
    imu.enable_timestamp(true);                    // Enable timestamp, (enabled=true, high_resolution=false) → void

    // --- Motion events ---
    // Steps, single/double taps, free fall and orientation changes are all
    // read back through poll_interrupt(); the latched flags clear on read.
    imu.configure_pedometer();                     // Configure pedometer, (threshold=16, …) → void
    imu.enable_pedometer(true);                    // Enable pedometer, (enabled=true) → void
    imu.configure_tap(1.0f);                       // Configure tap, (threshold_g=1.0, axes=0x07, …) → void
    imu.configure_free_fall();                     // Configure free fall, (threshold_mg=312, duration=3) → void
    imu.configure_orientation();                   // Configure orientation, (threshold_deg=80, four_d=false) → void
    imu.configure_interrupt_pins(false, false, true); // Configure interrupt pads, (active_low=false, open_drain=false, latched=true, …) → void

    // --- Stream into the FIFO ---
    // Continuous mode with a watermark of 60 words is drained once per second;
    // with both sensors undecimated every sample is a 6-word set (gyro XYZ, accel XYZ).
    imu.configure_fifo(6, 4, 1, 1, 60);            // Configure FIFO, (mode=6, odr=4, …) → void
    HAL_Delay(200);

    for (int iteration = 0; iteration < 600; iteration++) {   // 600 x 100 ms = 60 s
        // --- Sample, tilt and step count ---
        // read_all() returns one coherent sample; roll and pitch come from the
        // acceleration vector, the gyro magnitude shows rotation.
        bool dx, dg, dt;
        imu.data_ready(dx, dg, dt);                        // Check for new data, (bool&, bool&, bool&) → void
        if (dx && dg) {
            float a[3], g[3], t;
            imu.read_all(a, g, t);                         // Read one coherent sample, (float[3], float[3], float&) → void m/s², rad/s, °C
            float roll = atan2f(a[1], a[2]) * 57.2957795f;
            float pitch = atan2f(-a[0], sqrtf(a[1] * a[1] + a[2] * a[2])) * 57.2957795f;
            float gmag = sqrtf(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]);
            uint16_t steps = imu.step_count();             // Read step count, () → uint16_t
            printf("roll %.1f pitch %.1f |gyro| %.3f rad/s %.1f C steps %d\r\n", roll, pitch, gmag, t, (int)(steps));
        }

        // --- Report taps, free fall and orientation ---
        uint16_t status = imu.poll_interrupt();            // Poll interrupt status, () → uint16_t
        if (status & (LSM6DSLFull::SOURCE_SINGLE_TAP | LSM6DSLFull::SOURCE_DOUBLE_TAP)) {
            uint8_t taps, axes; bool negative;
            imu.tap_status(taps, axes, negative);          // Read tap event, (uint8_t&, uint8_t&, bool&) → void
            printf("TAP %s on axis mask %d\r\n", (status & LSM6DSLFull::SOURCE_DOUBLE_TAP) ? "double" : "single", (int)(axes));
        }
        if (status & LSM6DSLFull::SOURCE_FREE_FALL) {
            printf("FREE FALL\r\n");
        }
        if (status & LSM6DSLFull::SOURCE_ORIENTATION) {
            uint8_t orient = imu.orientation();            // Read orientation, () → uint8_t
            printf("orientation 0x%02X\r\n", (int)(orient));
        }

        // --- Drain the FIFO once per second ---
        if (iteration % 10 == 9) {
            uint8_t fifo[240];
            uint16_t pattern = imu.fifo_pattern();         // Read FIFO pattern, () → uint16_t
            uint16_t n = imu.fifo_count();                 // Read FIFO fill, () → uint16_t words
            uint16_t got = imu.read_fifo(fifo, sizeof(fifo) / 2); // Drain the FIFO, (uint8_t*, uint16_t words) → uint16_t words
            uint32_t ts = imu.timestamp();                 // Read timestamp, () → uint32_t
            printf("FIFO: %d words, pattern %d, %d sets, t=%d\r\n", (int)(n), (int)(pattern), (int)(got / 6), (int)(ts));
        }
        HAL_Delay(100);
    }
    while (true) {
        HAL_Delay(1000);
    }
}
