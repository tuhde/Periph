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
static void showText(const char* label, const char* value) {
    printf("%s %s\r\n", label, value);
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
    show("id", sensor.readId());                        // Read the ID register, () → int32_t

    // --- Daylight logger ---
    // autoRange() picks the gain and integration time that keep the count in
    // 1000–30000, so the same code works from a dark room to direct sunlight.
    for (int i = 0; i < 30; i++) {
        showf("lux", sensor.autoRange());               // Auto range, () → float lx
        show("white", sensor.readWhite());              // Read WHITE count, () → int32_t
        showf("gain", sensor.getGain());                // Gain, () → float
        show("integration_ms", sensor.getIntegrationTime());  // Integration time, () → uint16_t ms
        waitMs(1000);
    }

    // --- Threshold window ---
    // The VEML7700 has no interrupt pin: crossing the window sets flags in
    // ALS_INT, which the driver polls. Persistence 4 ignores brief flickers.
    int32_t raw = sensor.readRaw();                     // Read ALS count, () → int32_t
    if (raw < 0) raw = 0;
    const uint16_t low = (uint16_t)(raw / 2);
    const uint16_t high = (uint16_t)(raw * 2 > 65535 ? 65535 : raw * 2);
    sensor.setThresholds(low, high);                    // Threshold window, (low, high) → bool
    sensor.setPersistence(4);                           // Persistence, (count) → bool
    sensor.enableThresholdFlags(true);                  // Threshold flags, (enable) → bool
    show("window_low", low);
    show("window_high", high);
    showText("action", "cover and uncover the sensor");
    for (int i = 0; i < 20; i++) {
        const int32_t flags = sensor.readInterruptFlags();  // Threshold flags, () → int32_t
        show("count", sensor.readRaw());
        showText("state", (flags & Veml7700Full::FLAG_LOW) ? "below"
                          : (flags & Veml7700Full::FLAG_HIGH) ? "above" : "inside");
        waitMs(500);
    }
    sensor.enableThresholdFlags(false);

    // --- Power saving ---
    // Mode 4 refreshes the result only every few seconds and draws a few µA.
    sensor.setPowerSaving(4);                           // Power saving, (mode, enable = true) → bool
    for (int i = 0; i < 10; i++) {
        showf("lux_psm4", sensor.readLux());            // Read illuminance, () → float lx
        waitMs(1000);
    }
    sensor.setPowerSaving(4, false);

    // --- Shutdown ---
    // In shutdown the sensor draws 0.5 µA and keeps the last value readable.
    sensor.shutdown();                                  // Shut down, () → bool
    showf("last_lux", sensor.readLux());
    while (1) {}
}
