#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "PCF8566.h"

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

int passed = 0;
int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\r\n", label); passed++; }
    else       { printf("FAIL %s\r\n", label); failed++; }
}

static void check_near(float v, float lo, float hi, const char *label) {
    if (v >= lo && v <= hi) { printf("PASS %s\r\n", label); passed++; }
    else { printf("FAIL %s: %.4f not in [%.4f, %.4f]\r\n", label, (double)v, (double)lo, (double)hi); failed++; }
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x3E);
    // The PCF8566 is write-only: every call must complete without a bus error
    // (a NACK sets ok() to false); the display is judged by eye.
    PCF8566Minimal lcd(connection);
    check_true(connection.ok(), "init");
    for (uint8_t p = 0; p < 12; p++) lcd.set_digit_7seg(p, PCF8566Minimal::SEVEN_SEG[p % 10]);
    check_true(connection.ok(), "set_digit_7seg");
    uint8_t all[12];
    for (uint8_t i = 0; i < 12; i++) all[i] = PCF8566Minimal::SEVEN_SEG[8] | PCF8566Minimal::SEG_DP;
    check_true(lcd.write_raw(0, all, sizeof(all)) && connection.ok(), "write_raw");
    lcd.clear();
    check_true(connection.ok(), "clear");

    PCF8566Full full(connection);
    check_true(connection.ok() && full.columns_per_byte() == 2, "full_init");
    full.disable();
    full.enable();
    check_true(connection.ok(), "disable_enable");
    check_true(full.set_blink(PCF8566Full::BLINK_2_HZ) && full.set_blink(PCF8566Full::BLINK_OFF) && connection.ok(),
               "set_blink");
    full.set_power_saving(true);
    full.set_power_saving(false);
    check_true(connection.ok(), "set_power_saving");
    check_true(full.set_mode(1, PCF8566Full::BIAS_1_2) && full.columns_per_byte() == 8 && connection.ok(),
               "set_mode_static");
    check_true(full.set_bank(1, 1) && full.set_bank(0, 0) && connection.ok(), "set_bank");
    check_true(full.set_blink(PCF8566Full::BLINK_1_HZ, true) && full.set_blink(PCF8566Full::BLINK_OFF) &&
               connection.ok(), "set_blink_alternate");
    check_true(full.device_select(0) && connection.ok(), "device_select");
    check_true(full.set_mode(4, PCF8566Full::BIAS_1_3) && connection.ok(), "restore_1_4");
    full.clear();
    check_true(connection.ok(), "clear_full");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
