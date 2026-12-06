#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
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

static void onData(uint8_t status) {
    P("data ready 0x%02X\n", (unsigned)status);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, ITG3200Minimal::I2C_ADDRESS);

    ITG3200Full sensor(connection);                            // Create ITG3200 Full driver, (connection)
    sensor.init();                                           // Write the default configuration, () → void
    // ±2000 °/s, 256 Hz low-pass, 1 kHz output rate, PLL on the X gyro.

    char a[32], b[32], c[32];
    P("WHO_AM_I 0x%02X\n", sensor.whoAmI());                 // Read WHO_AM_I, () → uint8_t
    // 0x68 at AD0 = 0; bits 6:1 hold the I²C address.

    float x, y, z;
    sensor.readGyro(x, y, z);                                // Read angular rates, () → x, y, z in °/s
    // 14.375 LSB per °/s, minus the software offset.
    P("rates %s %s %s\n", fmt3(a, sizeof(a), x), fmt3(b, sizeof(b), y), fmt3(c, sizeof(c), z));
    int16_t rx, ry, rz;
    sensor.readRaw(rx, ry, rz);                              // Read raw counts, () → int16_t x3
    P("raw %d %d %d\n", (int)rx, (int)ry, (int)rz);
    P("temperature %s C\n", fmt3(a, sizeof(a), sensor.readTemperature())); // Read temperature, () → °C
    // 35 + (raw + 13200) / 280.
    float t;
    sensor.readAll(t, x, y, z);                              // Read temperature and rates, () → °C, x, y, z
    // One 8-byte burst from TEMP_OUT_H.

    sensor.setSampleRate(100.0f);                            // Set sample rate, (hz) → bool
    // SMPLRT_DIV; false if the rate is unreachable.
    P("sample rate %s Hz\n", fmt3(a, sizeof(a), sensor.getSampleRate())); // Read sample rate, () → Hz
    sensor.setDlpf(42);                                      // Set low-pass bandwidth, (bandwidthHz) → bool
    // 256/188/98/42/20/10/5 Hz; keeps the output rate.
    sensor.setClockSource(1);                                // Set clock source, (source) → bool
    // 0 internal, 1-3 PLL X/Y/Z gyro, 4/5 external.

    sensor.setStandby(false, false, true);                   // Set axis standby, (x, y, z) → void
    // Z gyro in standby.
    sensor.setStandby(false, false, false);
    sensor.sleep();                                          // Enter sleep mode, () → void
    sensor.wake();                                           // Leave sleep mode, () → void
    DELAY(50);

    float ox, oy, oz;
    sensor.calibrate(100, ox, oy, oz);                       // Calibrate, (samples, x, y, z) → bool
    // Keep the sensor still; stores the mean rate as the offset.
    P("offset %s %s %s\n", fmt3(a, sizeof(a), ox), fmt3(b, sizeof(b), oy), fmt3(c, sizeof(c), oz));
    sensor.setOffset(0.0f, 0.0f, 0.0f);                      // Set offset, (x, y, z) → void
    sensor.getOffset(ox, oy, oz);                            // Read offset, () → x, y, z in °/s

    sensor.configureInterrupt(false, false, true, true);     // Configure INT pin, (activeLow, openDrain, latch, anyReadClear) → void
    // Push-pull, active high, latched, any read clears.
    sensor.enableInterrupt(ITG3200Full::SOURCE_DATA_READY);  // Enable source, (source) → bool
    DELAY(10);
    P("status 0x%02X\n", sensor.pollInterrupt());            // Read INT_STATUS, () → uint8_t
    // SOURCE_* mask; the read clears the flags.
    sensor.disableInterrupt(ITG3200Full::SOURCE_DATA_READY); // Disable source, (source) → bool

    sensor.onInterrupt(onData);                              // Subscribe, (callback, intPin) → void
    // Needs an INT pin on the connection or the argument; callback(status).
    DELAY(1000);
    sensor.offInterrupt();                                   // Unsubscribe, () → void

    sensor.reset();                                          // Reset, () → void
    // H_RESET, waits 50 ms, re-applies the defaults.
    while (true) HAL_Delay(1000);
}
