#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Vcnl4200.h"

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

    I2CConnectionSTM32Cube connection(&hi2c1, Vcnl4200Minimal::I2C_ADDRESS);

    Vcnl4200Minimal sensor(connection);                 // Create VCNL4200 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, power on ALS and PS, () → bool
    float lx = sensor.readLux();                        // Read ambient light, () → float lux
    check_true(lx >= 0.0f && lx <= 1573.0f, "read_lux_range");
    sensor.readProximity();                             // Read proximity, () → uint16_t counts
    check_true(sensor.lastError() == Vcnl4200Minimal::ERR_NONE, "read_proximity");

    Vcnl4200Full full(connection);                      // Create VCNL4200 Full driver, (connection)
    full.init();
    check_true((full.deviceId() & 0xF0FF) == 0x1058, "device_id");  // Read the ID register, () → uint16_t
    full.readAls();                                     // Read raw ALS, () → uint16_t counts
    full.setAlsInterruptChannel(false);                // ALS interrupt channel, (white) → bool
    full.readWhite();                                   // Read raw white channel, () → uint16_t counts
    check_true(full.lastError() == Vcnl4200Minimal::ERR_NONE, "read_channels");
    full.setAlsIntegrationTime(100);                    // ALS integration time, (milliseconds) → bool
    check_true(full.getAlsIntegrationTime() == 100, "als_integration_roundtrip");
    full.setAlsIntegrationTime(50);
    check_true(full.setAlsPersistence(2), "set_als_persistence");  // ALS persistence, (count) → bool
    uint16_t low = 0, high = 0;
    full.setAlsThresholds(100, 20000);                  // ALS window, (low, high) → bool
    check_true(full.getAlsThresholds(low, high) && low == 100 && high == 20000, "als_thresholds_roundtrip");
    check_true(full.setPsResolution(16) && full.setPsDuty(160) && full.setPsIntegrationTime(1.0f)
               && full.setPsPersistence(2) && full.setPsMultiPulse(1) && full.setLedCurrent(50), "ps_configuration");
    full.setPsThresholds(300, 1000);                    // PS window, (low, high) → bool
    check_true(full.getPsThresholds(low, high) && low == 300 && high == 1000, "ps_thresholds_roundtrip");
    check_true(full.setPsCancellation(0) && full.setPsSunlight(false) && full.setPsSmartPersistence(false),
               "ps_options");
    full.setPsActiveForce(true);                        // Active-force mode, (on) → bool
    full.triggerPs();                                   // One PS measurement, () → uint16_t counts
    check_true(full.lastError() == Vcnl4200Minimal::ERR_NONE, "trigger_ps");
    full.setPsActiveForce(false);
    check_true(full.setPsLogicOutput(true) && full.setPsLogicOutput(false), "logic_output");
    check_true(full.enableInterrupt(Vcnl4200Minimal::SOURCE_PS_CLOSE | Vcnl4200Minimal::SOURCE_ALS_HIGH), "enable_interrupt");
    full.pollInterrupt();                               // Pending flags, () → uint8_t
    full.status();                                      // Interrupt flags, () → uint8_t
    check_true(full.disableInterrupt(Vcnl4200Minimal::SOURCE_PS_CLOSE | Vcnl4200Minimal::SOURCE_ALS_HIGH), "disable_interrupt");
    check_true(full.psDisable() && full.alsDisable() && full.psEnable() && full.alsEnable(), "power_control");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
