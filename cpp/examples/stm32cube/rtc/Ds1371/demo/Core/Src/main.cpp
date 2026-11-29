#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Ds1371.h"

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

static void show(const char* label, unsigned long value) {
    printf("%s %lu\r\n", label, value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02uT%02u:%02u:%02uZ weekday %u\r\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    HAL_Delay(ms);
}
static void onAlarm(uint8_t status) {
    printf("alarm status 0x%02X\r\n", status);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Ds1371Minimal::I2C_ADDRESS);
    Ds1371Full rtc(connection);                          // Create DS1371 Full driver, (connection)

    /* A stopped oscillator means the counter is meaningless. OSF is set at first
       power-up and after any oscillator stop; the counter has no epoch of its own,
       so seed it with Unix time (a fixed date here — use the host clock if any). */
    if (rtc.oscillatorStopped()) {                       // Read OSF, () → bool
        Ds1371Minimal::DateTime start = {2027, 1, 1, 5, 0, 0, 0};
        rtc.setDatetime(start);                          // Write UTC date/time, (DateTime) → bool
        show("oscillator was stopped - counter set", 1);
    }

    /* Elapsed-time clock: the counter is plain Unix time. */
    for (int i = 0; i < 10; i++) {
        Ds1371Minimal::DateTime dt;
        show("seconds", rtc.getSeconds());               // Read counter, () → uint32_t
        rtc.getDatetime(dt);                             // Read UTC date/time, (DateTime&) → void
        showDt("utc", dt);
        waitMs(1000);
    }

    /* 1 Hz square wave on SQW/INT (restarted by every counter write). */
    rtc.setSquareWave(1);                                // Square wave, (frequencyHz) → bool
    show("control", rtc.getControl());                   // Read CONTROL, () → uint8_t
    waitMs(3000);

    /* Periodic alarm: AF every 5 s, SQW/INT low until cleared. */
    rtc.onInterrupt(onAlarm);                            // Subscribe, (callback, intPin = nullptr) → void
    rtc.setAlarm(5, true);                               // Periodic alarm, (seconds, enableInterrupt) → bool
    rtc.enableInterrupt(Ds1371Full::SOURCE_ALARM);       // Alarm mode + INTCN/AIE/WACE, (source) → bool
    bool fired = false;
    for (int i = 0; i < 140 && !fired; i++) {
        fired = (rtc.pollInterrupt() & Ds1371Full::STATUS_ALARM) != 0;  // Read STATUS and clear AF, () → uint8_t
        waitMs(50);
    }
    show("alarm fired", fired);
    rtc.offInterrupt();                                  // Unsubscribe, () → void
    if (rtc.alarmFlag()) rtc.clearAlarmFlag();           // Read AF, () → bool; clear AF, () → void
    rtc.disableInterrupt(Ds1371Full::SOURCE_ALARM);      // Clear AIE/WACE/INTCN, (source) → bool

    /* Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire. */
    rtc.setWatchdog(2048);                               // Arm watchdog, (ticks) → bool
    for (int i = 0; i < 3; i++) {
        waitMs(200);
        rtc.feedWatchdog();                              // Reload watchdog, () → void
        show("fed watchdog, AF", rtc.alarmFlag());
    }
    show("watchdog seed (ticks)", rtc.getWatchdog());    // Read counter seed (also feeds), () → uint32_t
    waitMs(600);
    show("watchdog expired, AF", rtc.alarmFlag());       // AF stays set during the 250 ms pulse
    waitMs(300);
    show("after the 250 ms pulse, AF", rtc.alarmFlag()); // AF clears itself in watchdog mode
    rtc.disableInterrupt(Ds1371Full::SOURCE_WATCHDOG);   // Clear AIE/WACE/INTCN, (source) → bool

    /* With the counter disabled its three bytes are RAM. */
    rtc.disableAlarm();                                  // WACE = AIE = 0, () → void
    const uint8_t ram[3] = {0xCA, 0xFE, 0x42};
    rtc.writeRam(ram);                                   // Write RAM, (data[3]) → void
    uint8_t back[3];
    rtc.readRam(back);                                   // Read RAM, (data[3]) → void
    show("ram0", back[0]);
    show("ram1", back[1]);
    show("ram2", back[2]);

    /* Stopping the oscillator halts the counter and sets OSF. */
    rtc.stopOscillator();                                // EOSC = 1, () → void
    waitMs(1000);
    show("OSF after stop", rtc.oscillatorStopped());
    rtc.startOscillator();                               // EOSC = 0, () → void
    rtc.clearOscillatorFlag();                           // Clear OSF, () → void
    show("OSF after restart and clear", rtc.oscillatorStopped());
}
