#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Veml7700.h"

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

static void show(const char* label, long value) {
    printf("%s %ld\r\n", label, value);
}
static void showf(const char* label, float value) {
    printf("%s %.4f\r\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    HAL_Delay(ms);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Veml7700Minimal::I2C_ADDRESS);
    Veml7700Full sensor(connection);                    // Create VEML7700 Full driver, (connection)
    sensor.init();                                      // Check ID, gain ×1, 100 ms, power on, () → bool
                                                        // waits two integration times
    show("id", sensor.readId());                        // Read the ID register, () → int32_t
                                                        // 0xC481 for the 0x10 part
    showf("lux", sensor.readLux());                     // Read illuminance, () → float lx
                                                        // raw × resolution, linear
    show("raw", sensor.readRaw());                      // Read ALS count, () → int32_t
                                                        // 0–65535, -1 on error
    show("white", sensor.readWhite());                  // Read WHITE count, () → int32_t
                                                        // 0–65535, no lux conversion
    showf("resolution", sensor.resolution());           // Resolution, () → float lx per count
                                                        // 0.0672 at gain ×1, 100 ms

    sensor.setGain(2.0f);                               // Gain, (gain 0.125/0.25/1/2) → bool
                                                        // waits two integration times
    showf("gain", sensor.getGain());                    // Gain, () → float
                                                        // current ALS_GAIN
    sensor.setIntegrationTime(200);                     // Integration time, (ms 25/50/100/200/400/800) → bool
                                                        // waits two integration times
    show("integration_ms", sensor.getIntegrationTime());  // Integration time, () → uint16_t ms
                                                        // current ALS_IT
    sensor.setGain(1.0f);                               // Gain, (gain) → bool
                                                        // back to the default
    sensor.setIntegrationTime(100);                     // Integration time, (ms) → bool
                                                        // back to the default

    sensor.setPersistence(4);                           // Persistence, (count 1/2/4/8) → bool
                                                        // crossings needed before a flag is set
    sensor.setThresholds(100, 20000);                   // Threshold window, (low, high) → bool
                                                        // raw counts, ALS_WL / ALS_WH
    uint16_t low = 0, high = 0;
    sensor.getThresholds(low, high);                    // Threshold window, (low&, high&) → bool
                                                        // raw counts
    show("low", low);
    show("high", high);
    sensor.enableThresholdFlags(true);                  // Threshold flags, (enable) → bool
                                                        // ALS_INT_EN; no interrupt pin
    waitMs(500);
    show("flags", sensor.readInterruptFlags());         // Threshold flags, () → int32_t
                                                        // 0x8000 low, 0x4000 high
    sensor.enableThresholdFlags(false);                 // Threshold flags, (enable) → bool
                                                        // flags off again

    sensor.setPowerSaving(2);                           // Power saving, (mode 1–4, enable = true) → bool
                                                        // refresh 1100 ms at 100 ms integration
    sensor.setPowerSaving(2, false);                    // Power saving, (mode, enable) → bool
                                                        // back to continuous measurement

    sensor.shutdown();                                  // Shut down, () → bool
                                                        // ALS_SD = 1, 0.5 µA, last data kept
    sensor.wake();                                      // Wake, () → bool
                                                        // ALS_SD = 0, waits one integration time

    showf("auto_lux", sensor.autoRange());              // Auto range, () → float lx
                                                        // keeps the count within 1000–30000
    while (1) {}
}
