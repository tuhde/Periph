#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "PCF8563.h"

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

    I2CConnectionSTM32Cube connection(&hi2c1, PCF8563Minimal::I2C_ADDRESS);
    PCF8563Minimal rtc(connection);                          // Create PCF8563 driver, (connection)

    PCF8563Minimal::DateTime dt{2026, 9, 23, 3, 12, 0, 0};
    check_true(rtc.setDatetime(dt), "set_datetime");        // Write calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → bool

    PCF8563Minimal::DateTime readBack;
    rtc.getDatetime(readBack);                              // Read calendar clock, () → DateTime
    check_true(readBack.year == 2026 && readBack.month == 9 && readBack.day == 23 && readBack.weekday == 3,
               "datetime_roundtrip_date");
    check_true(readBack.hour == 12 && readBack.minute == 0, "datetime_roundtrip_time");

    PCF8563Full rtc_full(connection);                       // Create PCF8563 Full driver, (connection)
    check_true(rtc_full.clockValid(), "clock_valid_after_set_datetime");  // Query clock integrity, () → bool

    PCF8563Full::Alarm alarm{15, 6, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED};
    rtc_full.setAlarm(alarm);                               // Configure alarm, (minute, hour, day, weekday) → void
    PCF8563Full::Alarm alarmBack;
    rtc_full.getAlarm(alarmBack);                           // Read alarm, () → Alarm
    check_true(alarmBack.minute == 15 && alarmBack.hour == 6
               && alarmBack.day == PCF8563Full::ALARM_DISABLED
               && alarmBack.weekday == PCF8563Full::ALARM_DISABLED, "alarm_roundtrip");
    rtc_full.disableAlarm();                                // Disable alarm, () → void
    rtc_full.getAlarm(alarmBack);
    check_true(alarmBack.minute == PCF8563Full::ALARM_DISABLED, "alarm_disabled");
    rtc_full.clearAlarmFlag();                              // Clear alarm flag, () → void
    check_true(!rtc_full.alarmFlag(), "alarm_flag_clear");  // Read alarm flag, () → bool

    rtc_full.configureTimer(30, PCF8563Full::SourceClock::Hz1);  // Start countdown timer, (value, sourceClock, pulsed=false) → bool
    uint8_t remaining = rtc_full.readTimer();               // Read timer counter, () → uint8_t
    check_true(remaining > 0 && remaining <= 30, "timer_running");
    rtc_full.disableTimer();                                // Stop timer, () → void
    rtc_full.clearTimerFlag();                              // Clear timer flag, () → void
    check_true(!rtc_full.timerFlag(), "timer_flag_clear");  // Read timer flag, () → bool

    rtc_full.setCentury(1);                                 // Write century bit, (value 0|1) → void
    rtc_full.getDatetime(readBack);
    check_true(readBack.month == 9, "century_keeps_month");
    rtc_full.setCentury(0);
    check_true(rtc_full.setClockOutput(0), "clock_output_off");  // Drive CLKOUT, (frequencyHz) → bool

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
