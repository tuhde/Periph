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

// Minute alarm clock: checks the power-fail flag and sets the clock if it is
// set, prints the time for 10 s, arms an alarm for the next full minute
// (hours and minutes only) and reports it when COMP fires, then rounds the
// time with adjustTime and restarts the seconds with resetPrescaler.

static volatile uint8_t pendingFlags = 0;

static void onAlarm(uint8_t flags) {
    pendingFlags |= flags;
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, PCF8573Minimal::I2C_ADDRESS);

    PCF8573Full rtc(connection);                             // Create PCF8573 Full driver, (connection)

    // --- Has the clock kept time? ---
    // POWF is latched after a power failure; the counters are undefined then.
    bool failed = rtc.powerFailed();                         // Read power-fail flag, () → bool
    printf("power failed: %d\r\n", failed);
    if (failed) {
        rtc.setTime({1, 1, 0, 0});                           // Write clock, (Time {month, day, hour, minute}) → bool
        PCF8573Full::Flags f;
        rtc.readFlags(f);                                    // Read flags byte, () → Flags
        printf("clock set to 01-01 00:00, flags noda %d comp %d powf %d sec %d min %d\r\n",
            f.noda, f.comp, f.powf, f.secLevel, f.minLevel);
    }

    // --- Show the time ---
    // The chip has no seconds register, so the minute changes without warning.
    PCF8573Minimal::Time t;
    for (int i = 0; i < 10; ++i) {
        rtc.getTime(t);                                      // Read clock, () → Time
        printf("%02u-%02u %02u:%02u\r\n", t.month, t.day, t.hour, t.minute);
        HAL_Delay(1000);
    }

    // --- Alarm at the next full minute ---
    // With NODA set only hours and minutes are compared; COMP is set 4 ms
    // after the minute counter advances and stays set until cleared.
    rtc.getTime(t);                                          // Read clock, () → Time
    PCF8573Minimal::Time alarm = t;
    alarm.minute = (uint8_t)((t.minute + 1) % 60);
    if (alarm.minute == 0) alarm.hour = (uint8_t)((t.hour + 1) % 24);
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void
    rtc.setAlarm(alarm);                                     // Write alarm, (Time) → bool
    rtc.setCompareDate(false);                               // Select date compare, (compareDate) → void
    rtc.getAlarm(alarm);                                     // Read alarm, () → Time
    printf("alarm set for %02u:%02u\r\n", alarm.hour, alarm.minute);

    rtc.onInterrupt(onAlarm);                                // Subscribe to alarms, (callback, intPin=nullptr) → void
    bool fired = false;
    for (int i = 0; i < 130 && !fired; ++i) {
        fired = pendingFlags != 0 || rtc.pollInterrupt();    // Poll & clear COMP, () → bool
        HAL_Delay(500);
    }
    rtc.offInterrupt();                                      // Unsubscribe, () → void
    rtc.getTime(t);                                          // Read clock, () → Time
    if (fired) printf("ALARM at %02u:%02u\r\n", t.hour, t.minute);
    else printf("no alarm within 65 s\r\n");
    printf("alarm flag now: %d\r\n", rtc.alarmFlag());         // Read alarm flag, () → bool
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void

    // --- Trim the time ---
    // adjustTime rounds to the nearest minute; resetPrescaler restarts the
    // seconds at 0 (call it on a known second boundary).
    rtc.adjustTime();                                        // Round to the nearest minute, () → void
    rtc.resetPrescaler();                                    // Restart the seconds, () → void
    rtc.getTime(t);                                          // Read clock, () → Time
    printf("after adjust: %02u-%02u %02u:%02u\r\n", t.month, t.day, t.hour, t.minute);

    // --- Leap day ---
    // There is no year register: in a leap year write 29 February yourself
    // on 28 February before midnight. Here only the current day is rewritten.
    rtc.setDay(t.day);                                       // Write days counter, (day 1–31) → bool
    rtc.clearPowerFailed();                                  // Clear power-fail flag, () → void
    printf("done\r\n");
    while (true) HAL_Delay(1000);
}
