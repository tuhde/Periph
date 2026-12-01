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

static void onAlarm(uint8_t flags) {
    printf("alarm, flags=0x%02X\r\n", flags);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, PCF8573Minimal::I2C_ADDRESS);

    PCF8573Full rtc(connection);                             // Create PCF8573 Full driver, (connection)
                                                             // no bus access in the constructor

    rtc.setTime({9, 23, 14, 30});                            // Write clock, (Time {month 1–12, day 1–31, hour 0–23, minute 0–59}) → bool
                                                             // one execute-address write, then prescaler reset; clears POWF
    PCF8573Minimal::Time now;
    rtc.getTime(now);                                        // Read clock, () → Time
                                                             // no seconds, weekday or year on this chip
    bool failed = rtc.powerFailed();                         // Read power-fail flag, () → bool
                                                             // latched; the counters are undefined after a power failure
    rtc.clearPowerFailed();                                  // Clear power-fail flag, () → void
                                                             // rewrites the time counter unchanged
    PCF8573Full::Flags flags;
    rtc.readFlags(flags);                                    // Read flags byte, () → Flags {noda, comp, powf, secLevel, minLevel}
                                                             // secLevel / minLevel are the SEC and MIN output levels

    rtc.setAlarm({9, 24, 7, 0});                             // Write alarm, (Time {month, day, hour, minute}) → bool
                                                             // compared with the time counter once per minute
    PCF8573Minimal::Time alarm;
    rtc.getAlarm(alarm);                                     // Read alarm, () → Time
    rtc.setCompareDate(false);                               // Select date compare, (compareDate) → void
                                                             // false sets NODA: the alarm matches hours and minutes every day
    bool alarmSet = rtc.alarmFlag();                         // Read alarm flag, () → bool
                                                             // COMP; the COMP output is high while it is set
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void
                                                             // control 0x60

    rtc.adjustTime();                                        // Round to the nearest minute, () → void
                                                             // seconds < 30: −seconds, ≥ 30: carry into the minutes
    rtc.resetPrescaler();                                    // Restart the seconds, () → void
                                                             // seconds count from 0, no minute carry
    rtc.setDay(29);                                          // Write days counter, (day 1–31) → bool
                                                             // inserts 29 February in a leap year

    rtc.onInterrupt(onAlarm);                                // Subscribe to alarms, (callback, intPin=nullptr) → void
                                                             // COMP rising edge; without a pin call pollInterrupt()
    bool fired = rtc.pollInterrupt();                        // Poll & clear COMP, () → bool
    rtc.offInterrupt();                                      // Unsubscribe, () → void

    printf("%02u-%02u %02u:%02u power failed %d flags noda %d comp %d powf %d sec %d min %d\r\n",
        now.month, now.day, now.hour, now.minute, failed,
        flags.noda, flags.comp, flags.powf, flags.secLevel, flags.minLevel);
    printf("alarm %02u-%02u %02u:%02u comp %d fired %d\r\n",
        alarm.month, alarm.day, alarm.hour, alarm.minute, alarmSet, fired);
    while (true) HAL_Delay(1000);
}
