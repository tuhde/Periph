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

// Alarm clock: checks whether the clock survived (voltage-low flag) and sets
// it if not, prints the time for 10 s, arms an alarm for the next full
// minute, runs a 3 s one-shot countdown, then puts a 1 Hz square wave on
// CLKOUT for a few seconds.

static volatile uint8_t pendingFlags = 0;

static void onEvent(uint8_t flags) {
    pendingFlags |= flags;
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, PCF8563Minimal::I2C_ADDRESS);

    PCF8563Full rtc(connection);                             // Create PCF8563 Full driver, (connection)

    // --- Has the clock kept time? ---
    // VL is set at power-up and whenever VDD dropped below the low-voltage
    // threshold; the time can only be trusted again after it has been set.
    bool valid = rtc.clockValid();                           // Query clock integrity, () → bool
    printf("clock valid: %d\r\n", valid);
    if (!valid) {
        PCF8563Minimal::DateTime start{2026, 1, 1, 4, 0, 0, 0};
        rtc.setDatetime(start);                              // Write calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → bool
        printf("clock set to 2026-01-01 00:00:00\r\n");
    }

    // --- Show the time ---
    PCF8563Minimal::DateTime dt;
    for (int i = 0; i < 10; ++i) {
        rtc.getDatetime(dt);                                 // Read calendar clock, () → DateTime
        printf("%04u-%02u-%02u %02u:%02u:%02u\r\n",
            dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second);
        HAL_Delay(1000);
    }

    // --- Alarm at the next full minute ---
    // The alarm has minute resolution: matching on the minute alone fires
    // once the seconds roll over to 00. Without an INT pin the flags are
    // polled once per second.
    rtc.getDatetime(dt);                                     // Read calendar clock, () → DateTime
    uint8_t nextMinute = (uint8_t)((dt.minute + 1) % 60);
    PCF8563Full::Alarm alarm{nextMinute, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED};
    rtc.setAlarm(alarm);                                     // Configure alarm, (minute, hour, day, weekday) → void
    rtc.enableInterrupt(PCF8563Full::SOURCE_ALARM);          // Enable sources, (source) → void
    rtc.onInterrupt(onEvent);                                // Subscribe to interrupts, (callback, intPin=nullptr) → void
    printf("alarm set for minute %u\r\n", nextMinute);
    for (int i = 0; i < 65 && !(pendingFlags & PCF8563Full::SOURCE_ALARM); ++i) {
        if (!rtc.alarmFlag()) { HAL_Delay(1000); continue; }  // Read alarm flag, () → bool
        pendingFlags |= rtc.pollInterrupt();                 // Poll & clear flags, () → uint8_t
    }
    rtc.getDatetime(dt);                                     // Read calendar clock, () → DateTime
    printf("ALARM at %02u:%02u:%02u\r\n", dt.hour, dt.minute, dt.second);
    rtc.disableAlarm();                                      // Disable alarm, () → void

    // --- 3 s one-shot countdown ---
    // The timer reloads automatically; stop it after the first TF to make it
    // one-shot.
    pendingFlags = 0;
    rtc.configureTimer(3, PCF8563Full::SourceClock::Hz1);    // Start countdown timer, (value 1–255, sourceClock, pulsed=false) → bool
    rtc.enableInterrupt(PCF8563Full::SOURCE_TIMER);          // Enable sources, (source) → void
    int waitedMs = 0;
    while (!(pendingFlags & PCF8563Full::SOURCE_TIMER) && waitedMs < 5000) {
        if (rtc.timerFlag()) pendingFlags |= rtc.pollInterrupt();  // Read timer flag, () → bool
        HAL_Delay(100);
        waitedMs += 100;
    }
    printf("timer expired after about %d ms\r\n", waitedMs);
    rtc.disableInterrupt(PCF8563Full::SOURCE_ALARM | PCF8563Full::SOURCE_TIMER);  // Disable sources, (source) → void
    rtc.disableTimer();                                      // Stop timer, () → void
    rtc.offInterrupt();                                      // Unsubscribe, () → void

    // --- 1 Hz on CLKOUT, then off ---
    // Probe the CLKOUT pin (open drain, needs a pull-up) to see the square wave.
    rtc.setClockOutput(1);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
    printf("CLKOUT 1 Hz for 5 s\r\n");
    HAL_Delay(5000);
    rtc.setClockOutput(0);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
    printf("CLKOUT off\r\n");
    while (true) HAL_Delay(1000);
}
