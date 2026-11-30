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
    show("valid", rtc.valid());                          // Check REVID, () → bool
                                                          // the constructor left reset and started the oscillator if needed
    Max31341Minimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write date/time, (DateTime) → bool
                                                          // one burst, then Set_RTC pulse (10 ms); runs one second later
    rtc.getDatetime(dt);                                 // Read date/time, (DateTime&) → void
    showDt("time", dt);
    show("revision", rtc.revision());                    // Read REVID, () → uint8_t

    show("osf", rtc.oscillatorStopped());                // Read and consume OSF, () → bool
                                                          // Int_status_reg clears on read; other flags are kept
    rtc.stopOscillator();                                // OSCONZ = 1, () → void
    rtc.startOscillator();                               // OSCONZ = 0, () → void
    rtc.softReset();                                     // SWRSTN 0 → 1, () → void

    const int8_t ANY = Max31341Full::ANY;
    rtc.setAlarm(1, {30, 0, 12, ANY, ANY});              // Program alarm, (index, Alarm{second, minute, hour, day, date}) → bool
                                                          // ANY fields are masked; also sets A1IE/A2IE
    rtc.setAlarm(2, {ANY, 0, 7, 1, ANY});                // Alarm 2 has no seconds; day = weekday match, date = day of month
    Max31341Full::Alarm alarm;
    rtc.getAlarm(1, alarm);                              // Decode alarm, (index, Alarm&) → bool
    show("alarm1 hour", (unsigned long)alarm.hour);
    show("alarm1 flag", rtc.alarmFlag(1));               // Read and consume A1F/A2F, (index) → bool
    rtc.disableAlarm(2);                                 // A2IE = 0, (index) → bool
    show("flags", rtc.clearFlags());                     // Read all flags and drop them, () → uint8_t

    rtc.setTimer(32, 16, true);                          // Countdown, (count: 1..255, frequencyHz: 1024/256/64/16, repeat=false) → bool
                                                          // TIF every 32 / 16 Hz = 2 s
    rtc.pauseTimer();                                    // TPAUSE = 1, () → void
    show("timer", rtc.readTimer());                      // Read Timer_Count, () → uint8_t
    rtc.resumeTimer();                                   // TPAUSE = 0, () → void
    rtc.stopTimer();                                     // TE = 0, () → void

    rtc.setSquareWave(1);                                // Square wave on INTB/CLKOUT, (frequencyHz: 1/4096/8192/32768, 0 = interrupt output) → bool
    rtc.setExternalClock(0);                             // Sync input on INTA/CLKIN, (frequencyHz: 1/50/60/32768, 0 = internal) → bool

    rtc.setComparator(2.0f, false);                      // AIN comparator, (thresholdV: 1.3/1.7/2.0/2.2, rising=false) → bool
    rtc.setPowerManagement(Max31341Full::SUPPLY_AUTO);   // AIN = backup supply, (supply: SUPPLY_AUTO/VCC/BACKUP) → bool
                                                          // automatic switch-over; analog flag = power fail
    rtc.setTrickleCharger(0, false);                     // Trickle charger, (resistorKohm: 3/6/11, 0 = off, diode=false) → bool
                                                          // only enable with a rechargeable cell on AIN
    rtc.setDigitalInterruptPolarity(true);               // D1 edge, (rising) → void
    rtc.setTimeout(true);                                // I²C bus timeout, (enabled) → void

    rtc.enterDataRetention();                            // DATA_RETEN = 1, OSCONZ = 1, () → void
                                                          // 5 nA; clock stops, RAM and registers are kept
    rtc.exitDataRetention();                             // DATA_RETEN = 0, OSCONZ = 0, () → void

    const uint8_t msg[6] = {'P', 'e', 'r', 'i', 'p', 'h'};
    rtc.writeRam(0, msg, 6);                             // Write RAM, (address: 0..63, data, length) → bool
    uint8_t ram[6];
    rtc.readRam(0, ram, 6);                              // Read RAM, (address, data, length) → bool
    show("ram0", ram[0]);

    rtc.onInterrupt(onIrq);                              // Subscribe, (callback, intPin=nullptr) → void
                                                          // callback gets the Int_status_reg flags
    rtc.enableInterrupt(Max31341Full::SOURCE_ALARM1 | Max31341Full::SOURCE_TIMER);  // Int_en bits + INTCN = 1, (source) → bool
    show("status", rtc.pollInterrupt());                 // Read and clear flags, () → uint8_t
    rtc.disableInterrupt(Max31341Full::SOURCE_ALARM1 | Max31341Full::SOURCE_TIMER); // Clear Int_en bits, (source) → bool
    rtc.offInterrupt();                                  // Unsubscribe, () → void
}
