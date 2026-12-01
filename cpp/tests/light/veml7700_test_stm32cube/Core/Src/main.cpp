#include <stdio.h>
#include <math.h>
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

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\r\n", label); passed++; }
    else       { printf("FAIL %s\r\n", label); failed++; }
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();

    I2CConnectionSTM32Cube connection(&hi2c1, Veml7700Minimal::I2C_ADDRESS);

    Veml7700Minimal sensor(connection);                 // Create VEML7700 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, gain ×1, 100 ms, power on, () → bool
    const float lux = sensor.readLux();                 // Read illuminance, () → float lx
    check_true(lux >= 0.0f && lux <= 4405.0f, "read_lux_range");

    Veml7700Full full(connection);                      // Create VEML7700 Full driver, (connection)
    check_true(full.init(), "init_full");
    check_true((full.readId() & 0xFF) == 0x81, "read_id");  // Read the ID register, () → int32_t
    check_true(full.readRaw() >= 0, "read_raw");        // Read ALS count, () → int32_t
    check_true(full.readWhite() >= 0, "read_white");    // Read WHITE count, () → int32_t
    check_true(fabsf(full.resolution() - 0.0672f) < 1e-5f, "resolution_default");

    check_true(full.setGain(2.0f) && full.getGain() == 2.0f, "gain_roundtrip");
    check_true(full.setIntegrationTime(200) && full.getIntegrationTime() == 200, "integration_roundtrip");
    check_true(fabsf(full.resolution() - 0.0168f) < 1e-5f, "resolution_changed");
    full.setGain(1.0f);
    full.setIntegrationTime(100);

    full.setPersistence(4);
    uint16_t low = 0, high = 0;
    check_true(full.setThresholds(100, 20000) && full.getThresholds(low, high)
               && low == 100 && high == 20000, "thresholds_roundtrip");
    full.enableThresholdFlags(true);
    const int32_t flags = full.readInterruptFlags();    // Threshold flags, () → int32_t
    check_true(flags >= 0 && (flags & ~0xC000) == 0, "interrupt_flags_mask");
    full.enableThresholdFlags(false);
    full.setPersistence(1);

    check_true(full.setPowerSaving(1) && full.setPowerSaving(1, false), "power_saving");
    check_true(full.shutdown() && full.wake() && full.readRaw() >= 0, "shutdown_wake");

    const float autoLux = full.autoRange();             // Auto range, () → float lx
    const int32_t raw = full.readRaw();
    const bool atLimit = (full.getGain() == 0.125f && full.getIntegrationTime() == 25)
                         || (full.getGain() == 2.0f && full.getIntegrationTime() == 800);
    check_true(autoLux >= 0.0f, "auto_range_lux");
    check_true((raw >= 1000 && raw <= 30000) || atLimit, "auto_range_window");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
