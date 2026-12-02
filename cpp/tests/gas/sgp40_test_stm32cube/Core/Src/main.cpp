#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Sgp40.h"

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

    I2CConnectionSTM32Cube connection(&hi2c1, SGP40Minimal::ADDRESS);
    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    check_true(sensor.init(), "init");                       // Read serial number, () → bool

    uint64_t serial = 0;
    check_true(sensor.serial_number(serial) && serial > 0 && serial < (1ULL << 48), "serial_number");
    bool passed = false;
    check_true(sensor.self_test(passed) && passed, "self_test");
    SGP40Measurement m;
    check_true(sensor.read(m) && m.voc_raw > 0 && m.voc_raw < 0xFFFF && m.voc_index == 0, "read");
    HAL_Delay(1000);
    uint16_t raw = 0;
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "read_raw");
    HAL_Delay(1000);
    check_true(sensor.read_raw(raw, 45.0f, 22.5f) && raw > 0 && raw < 0xFFFF, "read_raw_compensated");
    HAL_Delay(1000);
    int32_t index = -1;
    check_true(sensor.read_voc_index(index) && index >= 0 && index <= 500, "read_voc_index");
    sensor.set_compensation(45.0f, 22.5f);
    HAL_Delay(1000);
    check_true(sensor.read(m) && m.voc_raw > 0, "set_compensation");
    sensor.clear_compensation();
    sensor.reset_algorithm();
    check_true(sensor.read_voc_index(index) && index == 0, "reset_algorithm");
    HAL_Delay(1000);
    check_true(sensor.read_word(0x3682) == (int32_t)(serial >> 32), "read_word");
    const uint8_t compensation[4] = {0x80, 0x00, 0x66, 0x66};
    check_true(sensor.write_command(0x260F, compensation, 4), "write_command");
    HAL_Delay(50);
    check_true(sensor.heater_off(), "heater_off");
    HAL_Delay(1000);
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "after_heater_off");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
