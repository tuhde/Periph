#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Ds1307.h"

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


// Converts "\n" to "\r\n" for the ST-LINK virtual COM port.
static void out(const char* fmt, ...) {
    char text[160];
    char line[320];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(text, sizeof(text), fmt, ap);
    va_end(ap);
    size_t j = 0;
    for (size_t i = 0; text[i] && j < sizeof(line) - 2; i++) {
        if (text[i] == '\n') line[j++] = '\r';
        line[j++] = text[i];
    }
    HAL_UART_Transmit(&huart2, reinterpret_cast<uint8_t*>(line), static_cast<uint16_t>(j), HAL_MAX_DELAY);
}
static void pause_ms(unsigned ms) { HAL_Delay(ms); }

static void print_dt(const Ds1307Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

static void run(Ds1307Full& rtc) {
    Ds1307Minimal::DateTime set = {2026, 11, 29, 7, 14, 30, 0};
    rtc.setDatetime(set);                                               // Write calendar clock, (year 2000–2099, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → bool
                                                                        // one 7-byte write; CH = 0 starts the oscillator, 24-hour mode
    Ds1307Minimal::DateTime dt;
    rtc.getDatetime(dt);                                                // Read calendar clock, () → DateTime
                                                                        // one burst read of 0x00–0x06; hour is always 0–23
    bool running = rtc.isRunning();                                     // Query oscillator, () → bool
                                                                        // true when SECONDS.CH = 0
    bool ok = rtc.valid();                                              // Query time validity, () → bool
                                                                        // false after a first power-up or a lost backup cell
    rtc.halt();                                                         // Stop the oscillator, () → void
                                                                        // CH = 1: minimises the backup current
    rtc.start();                                                        // Start the oscillator, () → void
                                                                        // CH = 0, the seconds value is kept

    rtc.setTime(9, 5, 0);                                               // Write time, (hour 0–23, minute, second) → bool
                                                                        // keeps CH and the current 12/24-hour mode
    uint8_t hour, minute, second;
    rtc.getTime(hour, minute, second);                                  // Read time, () → (hour, minute, second)
    rtc.setDate(2026, 11, 30, 1);                                       // Write date, (year, month, day, weekday 1=Mon…7=Sun) → bool
    uint16_t year;
    uint8_t month, day, weekday;
    rtc.getDate(year, month, day, weekday);                             // Read date, () → (year, month, day, weekday)

    rtc.setHourMode(true);                                              // Select 12/24-hour mode, (hour12) → void
                                                                        // re-enters the current hour in the new format
    rtc.setHourMode(false);                                             // Back to 24-hour mode, (hour12) → void

    rtc.setSquareWave(1);                                               // Enable square wave, (frequencyHz 1|4096|8192|32768|0=off) → bool
                                                                        // SQWE = 1; open-drain SQW/OUT needs a pull-up
    rtc.setSquareWave(0);                                               // Disable square wave, (0) → bool
                                                                        // SQWE = 0, the pin follows OUT
    rtc.setOutput(true);                                                // Drive SQW/OUT as a level, (level) → void
                                                                        // SQWE = 0, OUT = 1: open drain released
    uint8_t control = rtc.getControl();                                 // Read CONTROL, () → uint8_t
                                                                        // OUT bit 7, SQWE bit 4, RS bits 1:0

    const uint8_t msg[] = {'P', 'e', 'r', 'i', 'p', 'h'};
    rtc.writeRam(0, msg, sizeof(msg));                                  // Write battery-backed RAM, (address 0–55, data, length) → bool
                                                                        // starts at register 0x08 + address, no wrap past 55
    uint8_t data[7] = {0};
    rtc.readRam(0, data, 6);                                            // Read battery-backed RAM, (address 0–55, buf, length) → bool

    print_dt(dt);
    out("running=%d valid=%d\n", running ? 1 : 0, ok ? 1 : 0);
    out("%02u:%02u:%02u %04u-%02u-%02u weekday %u\n", (unsigned)hour, (unsigned)minute, (unsigned)second,
        (unsigned)year, (unsigned)month, (unsigned)day, (unsigned)weekday);
    out("CONTROL=0x%02X RAM=%s\n", (unsigned)control, (const char*)data);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Ds1307Minimal::I2C_ADDRESS); // Create I²C connection, (hi2c, addr=0x68)
    Ds1307Full rtc(connection);                                        // Create DS1307 Full driver, (connection)
    run(rtc);
    while (true) pause_ms(1000);
}
