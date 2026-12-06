#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include <math.h>
#include "ITG3200.h"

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

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) HAL_Delay(ms)

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, ITG3200Minimal::I2C_ADDRESS);

    // Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, OS in interrupt mode.
    // Warm the sensor with a finger to trigger it; then shutdown/wake and the
    // defaults (TOS 80 °C, THYS 75 °C) are restored.
    ITG3200Full sensor(connection);                            // Create ITG3200 Full driver, (connection)
    sensor.init();                                           // Write the default configuration, () → void

    char a[32], b[32], c[32];
    P("WHO_AM_I 0x%02X\n", sensor.whoAmI());                 // Read WHO_AM_I, () → uint8_t

    // --- Calibrate the zero-rate offset with the board at rest ---
    P("Keep the board still: calibrating...\n");
    DELAY(500);
    float ox, oy, oz;
    sensor.calibrate(100, ox, oy, oz);                       // Calibrate, (samples, x, y, z) → bool
    P("offset %s %s %s deg/s\n", fmt3(a, sizeof(a), ox), fmt3(b, sizeof(b), oy), fmt3(c, sizeof(c), oz));

    // --- Integrate the Z rate at 100 Hz for 10 s ---
    sensor.setSampleRate(100.0f);                            // Set sample rate, (hz) → bool
    P("Rotate the board about Z for 10 s\n");
    float heading = 0.0f;
    for (int i = 0; i < 1000; ++i) {
        float x, y, z;
        sensor.readGyro(x, y, z);                            // Read angular rates, () → x, y, z in °/s
        heading += z * 0.01f;
        DELAY(10);
    }
    P("heading change %s deg\n", fmt3(a, sizeof(a), heading));

    // --- Noise at rest for three low-pass settings ---
    static const uint16_t bandwidths[3] = { 256, 42, 5 };
    for (int k = 0; k < 3; ++k) {
        sensor.setDlpf(bandwidths[k]);                       // Set low-pass bandwidth, (bandwidthHz) → bool
        DELAY(50);
        float sum = 0.0f, sumSq = 0.0f;
        for (int i = 0; i < 100; ++i) {
            float x, y, z;
            sensor.readGyro(x, y, z);
            sum += z;
            sumSq += z * z;
            DELAY(10);
        }
        float mean = sum / 100.0f;
        float var = sumSq / 100.0f - mean * mean;
        float sigma = var > 0.0f ? sqrtf(var) : 0.0f;
        P("%d Hz low-pass: noise %s deg/s\n", (int)bandwidths[k], fmt3(a, sizeof(a), sigma));
    }

    P("temperature %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C

    // --- Data-ready flag reads, then sleep/wake and axis standby ---
    sensor.configureInterrupt(false, false, true, true);     // Configure INT pin, (activeLow, openDrain, latch, anyReadClear) → void
    sensor.enableInterrupt(ITG3200Full::SOURCE_DATA_READY);  // Enable source, (source) → bool
    int ready = 0;
    for (int i = 0; i < 100; ++i) {
        if (sensor.pollInterrupt() & ITG3200Full::SOURCE_DATA_READY) ++ready;  // Read INT_STATUS, () → uint8_t
        DELAY(10);
    }
    P("data-ready flags in 1 s: %d\n", ready);
    sensor.disableInterrupt(ITG3200Full::SOURCE_DATA_READY); // Disable source, (source) → bool

    sensor.sleep();                                          // Enter sleep mode, () → void
    DELAY(500);
    sensor.wake();                                           // Leave sleep mode, () → void
    sensor.setStandby(true, false, false);                   // Set axis standby, (x, y, z) → void
    DELAY(500);
    sensor.setStandby(false, false, false);
    int16_t rx, ry, rz;
    sensor.readRaw(rx, ry, rz);                              // Read raw counts, () → int16_t x3
    P("raw %d %d %d\n", (int)rx, (int)ry, (int)rz);
    sensor.reset();                                          // Reset, () → void
    while (true) HAL_Delay(1000);
}
