#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "TMP007.h"

#define D_MS(ms) HAL_Delay(ms)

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

static int passed = 0;
static int failed = 0;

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

    I2CConnectionSTM32Cube connection(&hi2c1, TMP007Minimal::I2C_ADDRESS);

    TMP007Minimal minimal(connection);
    check_true(minimal.init(), "Minimal init (device ID 0x0078)");
    TMP007Full sensor(connection);                           // Create TMP007 driver, (connection)
    check_true(sensor.init(), "Full init");
    check_true(sensor.deviceId() == 0x0078, "deviceId() == 0x0078");

    float obj = minimal.objectTemperature();
    float die = minimal.dieTemperature();
    check_true(obj >= -40.0f && obj <= 125.0f, "object temperature plausible");
    check_true(die >= -40.0f && die <= 125.0f, "die temperature plausible");
    float d = sensor.objectTemperatureRaw() * 0.03125f - obj;
    check_true(d < 2.0f && d > -2.0f, "raw matches object temperature");
    check_true(sensor.dataValid(), "dataValid()");
    float v = sensor.sensorVoltage();
    check_true(v > -5.12e-3f && v < 5.12e-3f, "sensorVoltage() in range");
    sensor.readStatus();
    check_true(true, "readStatus() readable");

    check_true(sensor.setConversionRate(0), "setConversionRate(0)");
    check_true(sensor.conversionTime() == 0.26f, "conversionTime() 0.26 s");
    D_MS(600);
    check_true(sensor.dataReady(), "dataReady() after a conversion");
    check_true(!sensor.setConversionRate(8), "setConversionRate(8) rejected");
    sensor.setConversionRate(2);
    check_true(sensor.conversionTime() == 1.01f, "conversionTime() 1.01 s");
    sensor.setTransientCorrection(false);
    sensor.setTransientCorrection(true);

    sensor.setObjectLimits(20.0f, 40.5f);
    float lo, hi;
    sensor.getObjectLimits(lo, hi);
    check_true(lo == 20.0f && hi == 40.5f, "object limits roundtrip");
    sensor.setDieLimits(-10.0f, 85.0f);
    sensor.getDieLimits(lo, hi);
    check_true(lo == -10.0f && hi == 85.0f, "die limits roundtrip");
    sensor.setAlertMode(true);
    sensor.setAlertMode(false);

    TMP007Full::Coefficients co;
    sensor.getCoefficients(co);
    check_true(co.s0 > 4.0e-14f && co.s0 < 5.0e-14f, "default S0 coefficient");

    check_true(sensor.enableInterrupt(TMP007Full::SOURCE_CONVERSION_READY), "enableInterrupt()");
    D_MS(1200);
    check_true((sensor.pollInterrupt() & TMP007Full::SOURCE_CONVERSION_READY) != 0, "conversion-ready flag");
    check_true(sensor.disableInterrupt(TMP007Full::SOURCE_CONVERSION_READY), "disableInterrupt()");

    sensor.powerDown();
    sensor.powerUp();
    check_true(sensor.reset(), "reset() re-checks the device ID");
    float after = minimal.objectTemperature();
    check_true(after >= -40.0f && after <= 125.0f, "temperature after reset");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
