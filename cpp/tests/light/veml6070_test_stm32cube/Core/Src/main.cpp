#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include <math.h>
#include "Veml6070.h"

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
#define CHECK(c, l) check_true((c), (l))
#define NEAR(v, lo, hi, l) check_true(((v) >= (lo) && (v) <= (hi)), (l))
#define TEST_DELAY_MS(ms) HAL_Delay(ms)



int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x38);
    I2CConnectionSTM32Cube connectionMsb(&hi2c1, 0x39);
    I2CConnectionSTM32Cube ara(&hi2c1, 0x18);
    VEML6070Full sensor(connection, connectionMsb, &ara);

    CHECK(sensor.init(), "init");                           // Clear ACK, start at 1T, () → bool
    CHECK(sensor.command() == 0x06, "init_command");
    CHECK(sensor.getIntegrationTime() == 1.0f, "integration_time_default");
    CHECK(fabsf(sensor.refreshTime(300.0f) - 0.125f) < 1e-6f, "refresh_time_300k");
    TEST_DELAY_MS(250);
    uint16_t steps = 0;
    CHECK(sensor.readUva(steps), "read_uva");               // Read UVA, (steps&) → bool
    float irradiance = -1.0f;
    CHECK(sensor.readIrradiance(irradiance, 300.0f), "read_irradiance");
    NEAR(irradiance, 0.0f, 2000.0f, "read_irradiance_range");
    CHECK(sensor.setIntegrationTime(0.5f) && sensor.getIntegrationTime() == 0.5f, "integration_time_0.5");
    CHECK(sensor.setIntegrationTime(2.0f) && sensor.getIntegrationTime() == 2.0f, "integration_time_2");
    CHECK(sensor.setIntegrationTime(4.0f) && sensor.getIntegrationTime() == 4.0f, "integration_time_4");
    CHECK(sensor.setIntegrationTime(1.0f) && sensor.getIntegrationTime() == 1.0f, "integration_time_1");
    CHECK(!sensor.setIntegrationTime(3.0f), "integration_time_invalid");
    TEST_DELAY_MS(250);
    CHECK(sensor.readUva(steps), "read_uva_after_it");
    CHECK(sensor.shutdown() && (sensor.command() & 0x01) == 0x01, "shutdown_bit");
    CHECK(sensor.wake() && sensor.command() == 0x06, "wake_bit");
    CHECK(sensor.setAck(true, 145) && sensor.command() == 0x36, "set_ack_145");
    CHECK(sensor.disableInterrupt() && sensor.command() == 0x16, "disable_interrupt");
    CHECK(sensor.enableInterrupt(102) && sensor.command() == 0x26, "enable_interrupt_102");
    int p = sensor.pollInterrupt();
    CHECK(p == 0 || p == 1, "poll_interrupt_value");
    CHECK(sensor.disableInterrupt(), "disable_interrupt_final");
    CHECK(sensor.pollInterrupt() == 0, "poll_interrupt_released");
    TEST_DELAY_MS(250);
    CHECK(sensor.readUva(steps), "read_uva_final");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
