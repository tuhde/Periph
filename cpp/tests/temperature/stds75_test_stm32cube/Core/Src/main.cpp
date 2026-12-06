#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "STDS75.h"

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

    I2CConnectionSTM32Cube connection(&hi2c1, STDS75Minimal::I2C_ADDRESS);

    STDS75Minimal minimal(connection);
    minimal.init();
    STDS75Full sensor(connection);                            // Create STDS75 driver, (connection)
    sensor.init();                                           // Read CONF into the shadow, () → void
    sensor.writeConfig(0x00);
    HAL_Delay(150);
    float t = minimal.readTemperature();
    check_true(t >= -40.0f && t <= 125.0f, "temperature_plausible");
    float d = sensor.readRaw() / 256.0f - t;
    check_true(d < 1.0f && d > -1.0f, "raw_matches_temperature");
    check_true(sensor.readConfig() == 0x00, "default_config");
    check_true(sensor.getTos() == 80.0f && sensor.getThys() == 75.0f, "default_limits");

    sensor.setTos(40.5f);
    check_true(sensor.getTos() == 40.5f, "tos_roundtrip");
    sensor.setThys(-10.5f);
    check_true(sensor.getThys() == -10.5f, "thys_roundtrip");
    sensor.setTos(80.0f);
    sensor.setThys(75.0f);

    check_true(sensor.setResolution(12) && sensor.getResolution() == 12 && sensor.conversionTime() == 1.2f, "resolution");
    check_true(!sensor.setResolution(13), "resolution_invalid");
    sensor.setResolution(9);
    check_true(sensor.setFaultTolerance(4) && ((sensor.readConfig() >> 3) & 3) == 2, "fault_tolerance");
    check_true(!sensor.setFaultTolerance(3), "fault_tolerance_invalid");
    sensor.setFaultTolerance(1);
    sensor.setPolarity(true);
    check_true((sensor.readConfig() & 0x04) != 0, "polarity");
    sensor.setPolarity(false);
    sensor.setThermostatMode(true);
    check_true((sensor.readConfig() & 0x02) != 0, "thermostat_mode");
    sensor.setThermostatMode(false);
    check_true(sensor.readConfig() == 0x00, "config_restored");

    sensor.shutdown();
    check_true(sensor.isShutdown(), "shutdown");
    sensor.wake();
    check_true(!sensor.isShutdown(), "wake");
    HAL_Delay(150);

    // TOS below ambient makes the alert model active; restoring the defaults clears it.
    sensor.setThys(t - 21.0f);
    sensor.setTos(t - 20.0f);
    check_true(sensor.pollInterrupt(), "poll_interrupt_active");
    sensor.setTos(80.0f);
    sensor.setThys(75.0f);
    check_true(!sensor.pollInterrupt(), "poll_interrupt_clear");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
