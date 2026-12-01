#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "PCF8573.h"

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

    I2CConnectionSTM32Cube connection(&hi2c1, PCF8573Minimal::I2C_ADDRESS);
    PCF8573Minimal rtc(connection);                          // Create PCF8573 driver, (connection)

    check_true(rtc.setTime({9, 23, 12, 0}), "set_time");     // Write clock, (Time {month, day, hour, minute}) → bool
    PCF8573Minimal::Time t;
    rtc.getTime(t);                                          // Read clock, () → Time
    check_true(t.month == 9 && t.day == 23 && t.hour == 12 && t.minute == 0, "time_roundtrip");

    PCF8573Full rtc_full(connection);                        // Create PCF8573 Full driver, (connection)
    check_true(!rtc_full.powerFailed(), "power_failed_clear_after_set_time");  // Read power-fail flag, () → bool

    check_true(rtc_full.setAlarm({12, 31, 6, 15}), "set_alarm");  // Write alarm, (Time) → bool
    PCF8573Minimal::Time a;
    rtc_full.getAlarm(a);                                    // Read alarm, () → Time
    check_true(a.month == 12 && a.day == 31 && a.hour == 6 && a.minute == 15, "alarm_roundtrip");
    PCF8573Full::Flags f;
    rtc_full.setCompareDate(false);                          // Select date compare, (compareDate) → void
    rtc_full.readFlags(f);                                   // Read flags byte, () → Flags
    check_true(f.noda, "noda_set");
    rtc_full.setCompareDate(true);
    rtc_full.readFlags(f);
    check_true(!f.noda, "noda_reset");
    rtc_full.clearAlarmFlag();                               // Clear alarm flag, () → void
    check_true(!rtc_full.alarmFlag(), "alarm_flag_clear");   // Read alarm flag, () → bool

    check_true(rtc_full.setDay(29), "set_day");              // Write days counter, (day 1–31) → bool
    rtc_full.getTime(t);
    check_true(t.day == 29, "set_day_readback");
    rtc_full.clearPowerFailed();                             // Clear power-fail flag, () → void
    rtc_full.getTime(t);
    check_true(t.month == 9 && t.day == 29, "time_kept_after_clear_power_failed");
    rtc_full.resetPrescaler();                               // Restart the seconds, () → void

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
