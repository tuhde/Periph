#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Max31341.h"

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
static void showDt(const char* label, const Max31341Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02u %02u:%02u:%02u weekday %u\r\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    HAL_Delay(ms);
}
static void onIrq(uint8_t status) {
    printf("interrupt status 0x%02X\r\n", status);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Max31341Minimal::I2C_ADDRESS);
    Max31341Full rtc(connection);                          // Create MAX31341 Full driver, (connection)
    show("revision", rtc.revision());                    // Read REVID, () → uint8_t
    Max31341Minimal::DateTime dt;

    // --- A stopped oscillator means the time is not valid ---
    // OSF is set after the first power-up; the chip comes out of reset with the
    // oscillator off, which the constructor fixes. Set a known time once.
    if (rtc.oscillatorStopped()) {                       // Read and consume OSF, () → bool
        Max31341Minimal::DateTime start = {2027, 1, 1, 5, 12, 0, 0};
        rtc.setDatetime(start);                          // Write date/time, (DateTime) → bool
        show("oscillator had stopped - clock set", 1);
    }
    rtc.clearFlags();                                    // Drop stale flags, () → uint8_t
    rtc.setTimeout(true);                                // Keep the I²C bus timeout, (enabled) → void

    // --- The running clock ---
    for (int i = 0; i < 10; i++) {
        rtc.getDatetime(dt);                             // Read date/time, (DateTime&) → void
        showDt("time", dt);
        waitMs(1000);
    }

    // --- Alarm 1 five seconds ahead (hour, minute and second match) ---
    const int8_t ANY = Max31341Full::ANY;
    rtc.getDatetime(dt);
    unsigned long total = dt.hour * 3600UL + dt.minute * 60UL + dt.second + 5;
    rtc.setAlarm(1, {(int8_t)(total % 60), (int8_t)((total / 60) % 60), (int8_t)((total / 3600) % 24), ANY, ANY});  // Program alarm, (index, Alarm) → bool
    Max31341Full::Alarm alarm;
    rtc.getAlarm(1, alarm);                              // Decode alarm, (index, Alarm&) → bool
    show("alarm 1 second", (unsigned long)alarm.second);
    rtc.onInterrupt(onIrq);                              // Subscribe, (callback, intPin=nullptr) → void
    rtc.enableInterrupt(Max31341Full::SOURCE_ALARM1);    // A1IE + INTCN = 1, (source) → bool
    bool fired = false;
    for (int i = 0; i < 16 && !fired; i++) {
        uint8_t status = rtc.pollInterrupt();            // Read and clear flags, () → uint8_t
        show("flags", status);
        fired = (status & Max31341Full::SOURCE_ALARM1) != 0;
        waitMs(500);
    }
    show("alarm 1 fired", fired);
    rtc.offInterrupt();                                  // Unsubscribe, () → void
    rtc.disableInterrupt(Max31341Full::SOURCE_ALARM1);   // Clear A1IE, (source) → bool
    rtc.disableAlarm(1);                                 // A1IE = 0, (index) → bool
    show("alarm 1 flag now", rtc.alarmFlag(1));          // Read and consume A1F, (index) → bool

    // --- Repeating countdown: 32 counts at 16 Hz = 2 s ---
    rtc.setTimer(32, 16, true);                          // Countdown, (count, frequencyHz, repeat) → bool
    for (int i = 0; i < 3; i++) {
        waitMs(2100);
        show("timer flag", (rtc.clearFlags() & Max31341Full::SOURCE_TIMER) != 0);
        show("count", rtc.readTimer());                  // Read Timer_Count, () → uint8_t
    }
    rtc.pauseTimer();                                    // TPAUSE = 1, () → void
    show("paused at", rtc.readTimer());
    waitMs(1000);
    show("still", rtc.readTimer());
    rtc.resumeTimer();                                   // TPAUSE = 0, () → void
    rtc.stopTimer();                                     // TE = 0, () → void

    // --- 1 Hz square wave on INTB/CLKOUT ---
    rtc.setExternalClock(0);                             // Internal oscillator, (frequencyHz) → bool
    rtc.setSquareWave(1);                                // Square wave, (frequencyHz) → bool
    show("1 Hz square wave on INTB/CLKOUT", 1);
    waitMs(3000);

    // --- 64 bytes of RAM ---
    const uint8_t msg[5] = {'h', 'e', 'l', 'l', 'o'};
    rtc.writeRam(0, msg, 5);                             // Write RAM, (address, data, length) → bool
    uint8_t ram[5];
    rtc.readRam(0, ram, 5);                              // Read RAM, (address, data, length) → bool
    show("RAM[0]", ram[0]);

    // --- Backup supply on AIN ---
    // Only with a super-capacitor or rechargeable cell on AIN: power management
    // with automatic switch-over and a 3 kΩ trickle charger. Skipped by default.
    const bool supercapAttached = false;
    if (supercapAttached) {
        rtc.setPowerManagement(Max31341Full::SUPPLY_AUTO);  // D_MODE = 01, automatic, (supply) → bool
        rtc.setTrickleCharger(3);                        // 3 kΩ + Schottky, (resistorKohm, diode) → bool
    } else {
        rtc.setTrickleCharger(0);                        // Charger off
        show("trickle charger skipped (no super-capacitor)", 0);
    }

    // --- Analog comparator and digital input ---
    // Drive AIN across 1.7 V (or toggle D1) during the next 3 s to see the flags.
    rtc.setComparator(1.7f, false);                      // D_MODE = 00, BREF, AIP, (thresholdV, rising) → bool
    rtc.setDigitalInterruptPolarity(false);              // D1 falling edge, (rising) → void
    rtc.clearFlags();
    waitMs(3000);
    uint8_t flags = rtc.clearFlags();
    show("analog flag", (flags & Max31341Full::SOURCE_ANALOG) != 0);
    show("digital flag", (flags & Max31341Full::SOURCE_DIGITAL) != 0);

    // --- Data retention: 5 nA, the clock stops ---
    rtc.getDatetime(dt);
    showDt("before", dt);
    rtc.enterDataRetention();                            // DATA_RETEN, then OSCONZ, () → void
    waitMs(2000);
    rtc.exitDataRetention();                             // back to normal operation, () → void
    rtc.getDatetime(dt);
    showDt("after", dt);

    // --- Stopping the oscillator sets OSF ---
    rtc.stopOscillator();                                // OSCONZ = 1, () → void
    waitMs(1000);
    rtc.startOscillator();                               // OSCONZ = 0, () → void
    show("OSF after stop/start", rtc.oscillatorStopped());
    rtc.softReset();                                     // SWRSTN 0 → 1, () → void
}
