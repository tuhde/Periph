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

static void onEvent(uint8_t flags) {
    printf("interrupt flags=0x%02X\r\n", flags);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, PCF8563Minimal::I2C_ADDRESS);

    PCF8563Full rtc(connection);                             // Create PCF8563 Full driver, (connection)
                                                             // reads the control registers as a bus check; no writes

    PCF8563Minimal::DateTime dt{2026, 9, 23, 3, 14, 30, 0};
    rtc.setDatetime(dt);                                     // Write calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → bool
                                                             // one burst 0x02–0x08; clears VL, C = 0
    rtc.getDatetime(dt);                                     // Read calendar clock, () → DateTime
                                                             // one burst read; the counters are frozen during the access
    bool valid = rtc.clockValid();                           // Query clock integrity, () → bool
                                                             // false after power-up or a brown-out (VL = 1)
    rtc.clearVl();                                           // Clear voltage-low flag, () → void
                                                             // rewrites the seconds value unchanged
    rtc.stop();                                              // Stop the clock, () → void
                                                             // STOP = 1; CLKOUT at 32.768 kHz keeps running
    rtc.start();                                             // Release the clock, () → void

    PCF8563Full::Alarm alarm{0, 9, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED};
    rtc.setAlarm(alarm);                                     // Configure alarm, (minute, hour, day, weekday; ALARM_DISABLED = ignore) → void
                                                             // fires daily at 09:00
    rtc.getAlarm(alarm);                                     // Read alarm, () → Alarm
                                                             // disabled fields decode as ALARM_DISABLED
    bool af = rtc.alarmFlag();                               // Read alarm flag, () → bool
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void
                                                             // writes AF = 0 and TF = 1 (unchanged)
    rtc.disableAlarm();                                      // Disable alarm, () → void
                                                             // all AE_x = 1 and AIE = 0

    rtc.configureTimer(10, PCF8563Full::SourceClock::Hz1, false);  // Start countdown timer, (value 1–255, sourceClock, pulsed=false) → bool
                                                             // 10 / 1 Hz = 10 s period, then TF is set
    uint8_t remaining = rtc.readTimer();                     // Read timer counter, () → uint8_t
                                                             // live value, read twice until consistent
    bool tf = rtc.timerFlag();                               // Read timer flag, () → bool
    rtc.clearTimerFlag();                                    // Clear timer flag, () → void
    rtc.disableTimer();                                      // Stop timer, () → void
                                                             // TE = 0, TD = 11 (1/60 Hz) for power saving

    rtc.setClockOutput(1);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
                                                             // 1 Hz square wave on the open-drain CLKOUT pin
    rtc.setClockOutput(0);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
                                                             // 0 = high impedance, saves power
    rtc.setCentury(0);                                       // Write century bit, (value 0|1) → void
                                                             // toggled by the chip at the 99 → 00 rollover

    rtc.onInterrupt(onEvent);                                // Subscribe to interrupts, (callback, intPin=nullptr) → void
                                                             // needs an INT pin on the connection or the intPin argument
    rtc.enableInterrupt(PCF8563Full::SOURCE_ALARM | PCF8563Full::SOURCE_TIMER);  // Enable sources, (source) → void
                                                             // sets AIE and TIE
    uint8_t flags = rtc.pollInterrupt();                     // Poll & clear flags, () → uint8_t
                                                             // returns AF/TF and clears the ones that were set
    rtc.disableInterrupt(PCF8563Full::SOURCE_ALARM | PCF8563Full::SOURCE_TIMER);  // Disable sources, (source) → void
    rtc.offInterrupt();                                      // Unsubscribe, () → void

    printf("%04u-%02u-%02u %02u:%02u:%02u valid=%d\r\n",
        dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, valid);
    printf("alarm %u:%02u af=%d timer=%u tf=%d flags=0x%02X\r\n",
        alarm.hour, alarm.minute, af, remaining, tf, flags);
    while (true) HAL_Delay(1000);
}
