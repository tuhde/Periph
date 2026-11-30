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

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\r\n", label); passed++; }
    else       { printf("FAIL %s\r\n", label); failed++; }
}

static void waitMs(unsigned ms) {
    HAL_Delay(ms);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();

    I2CConnectionSTM32Cube connection(&hi2c1, Max31341Minimal::I2C_ADDRESS);
    Max31341Minimal rtc(connection);                        // Create MAX31341 driver, (connection)
    check_true(rtc.valid(), "construct_minimal");           // Check REVID, () → bool

    Max31341Minimal::DateTime dt{2027, 1, 1, 5, 12, 0, 0};
    check_true(rtc.setDatetime(dt), "set_datetime");        // Write date/time, (DateTime) → bool
    waitMs(1200);
    Max31341Minimal::DateTime readBack;
    rtc.getDatetime(readBack);                              // Read date/time, (DateTime&) → void
    check_true(readBack.year == 2027 && readBack.month == 1 && readBack.day == 1 && readBack.weekday == 5,
               "datetime_roundtrip_date");
    check_true(readBack.hour == 12 && readBack.minute == 0 && readBack.second <= 3, "datetime_roundtrip_time");

    Max31341Minimal::DateTime late{2105, 2, 28, 4, 23, 59, 59};
    rtc.setDatetime(late);
    waitMs(1200);
    rtc.getDatetime(readBack);
    check_true(readBack.year == 2105 && ((readBack.month == 2 && readBack.day == 28) ||
                                         (readBack.month == 3 && readBack.day == 1)), "datetime_century");

    Max31341Full rtc_full(connection);                      // Create MAX31341 Full driver, (connection)
    check_true(rtc_full.revision() == 0x1, "revision");     // Read REVID, () → uint8_t
    rtc_full.clearFlags();                                  // Read and drop all flags, () → uint8_t
    check_true(!rtc_full.oscillatorStopped(), "oscillator_running_after_set");

    const uint8_t ram0[3] = {0x12, 0x34, 0x56};
    const uint8_t ram60[4] = {0xCA, 0xFE, 0x42, 0x99};
    uint8_t back[4] = {0, 0, 0, 0};
    rtc_full.writeRam(0, ram0, 3);                          // Write RAM, (address, data, length) → bool
    rtc_full.writeRam(60, ram60, 4);
    rtc_full.readRam(0, back, 3);                           // Read RAM, (address, data, length) → bool
    bool ramOk = back[0] == 0x12 && back[1] == 0x34 && back[2] == 0x56;
    rtc_full.readRam(60, back, 4);
    ramOk = ramOk && back[0] == 0xCA && back[1] == 0xFE && back[2] == 0x42 && back[3] == 0x99;
    check_true(ramOk, "ram_roundtrip");

    const int8_t ANY = Max31341Full::ANY;
    rtc_full.setAlarm(2, {ANY, 30, 6, 3, ANY});             // Program alarm, (index, Alarm) → bool
    Max31341Full::Alarm alarm;
    rtc_full.getAlarm(2, alarm);                            // Decode alarm, (index, Alarm&) → bool
    check_true(alarm.second == ANY && alarm.minute == 30 && alarm.hour == 6 && alarm.day == 3 && alarm.date == ANY,
               "alarm_roundtrip");
    rtc_full.disableAlarm(2);                               // A2IE = 0, (index) → bool

    rtc_full.setAlarm(1, {ANY, ANY, ANY, ANY, ANY});        // once per second
    waitMs(1200);
    check_true(rtc_full.alarmFlag(1), "alarm_flag_set");    // Read and consume A1F, (index) → bool
    rtc_full.disableAlarm(1);

    rtc_full.setTimer(16, 16);                              // Countdown 1 s, (count, frequencyHz, repeat) → bool
    waitMs(1300);
    check_true((rtc_full.clearFlags() & Max31341Full::SOURCE_TIMER) != 0, "timer_flag_set");
    rtc_full.stopTimer();                                   // TE = 0, () → void
    uint8_t count = rtc_full.readTimer();                   // Read Timer_Count, () → uint8_t
    check_true(count == 0 || count == 16, "timer_stopped");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
