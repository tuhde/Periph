#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "BQ32000.h"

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

static void print_dt(const BQ32000Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

// Build with -DSUPERCAP=1 to enable the trickle charger (only with a supercap on VBACK).
#ifndef SUPERCAP
#define SUPERCAP 0
#endif

// Build-host time from __DATE__ ("Nov 28 2026") and __TIME__ ("14:30:00").
static BQ32000Minimal::DateTime host_time() {
    static const char months[] = "JanFebMarAprMayJunJulAugSepOctNovDec";
    const char* d = __DATE__;
    const char* t = __TIME__;
    BQ32000Minimal::DateTime dt;
    int m = 0;
    while (m < 12 && strncmp(months + 3 * m, d, 3) != 0) m++;
    dt.month = (uint8_t)(m + 1);
    dt.day = (uint8_t)((d[4] == ' ' ? 0 : d[4] - '0') * 10 + (d[5] - '0'));
    dt.year = (uint16_t)atoi(d + 7);
    dt.hour = (uint8_t)((t[0] - '0') * 10 + (t[1] - '0'));
    dt.minute = (uint8_t)((t[3] - '0') * 10 + (t[4] - '0'));
    dt.second = (uint8_t)((t[6] - '0') * 10 + (t[7] - '0'));
    // Sakamoto's day-of-week, 0 = Sunday.
    static const int k[] = {0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4};
    int y = dt.year - (dt.month < 3 ? 1 : 0);
    dt.weekday = (uint8_t)((y + y / 4 - y / 100 + y / 400 + k[dt.month - 1] + dt.day) % 7);
    return dt;
}

static void show(BQ32000Full& rtc) {
    BQ32000Minimal::DateTime dt;
    rtc.getDatetime(dt);                                                // Read calendar clock, () → DateTime
    print_dt(dt);
}

static void run(BQ32000Full& rtc) {
    // --- Is the stored time valid? ---
    // OF is always set after the very first power-up and after any oscillator dropout. Then
    // the oscillator is force-started (STOP 1 → 0) and the clock seeded from the build-host
    // time; setDatetime also clears OF.
    bool failed = rtc.oscillatorFailed();                               // Query oscillator-fail flag, () → bool
    out("oscillator_failed: %d\n", failed ? 1 : 0);
    if (failed) {
        rtc.stopOscillator();                                           // Stop the oscillator, () → void
        rtc.startOscillator();                                          // Start the oscillator, () → void
        rtc.setDatetime(host_time());                                   // Write calendar clock, (DateTime) → bool
        out("clock seeded from build-host time\n");
    }

    // --- Watch it tick ---
    for (int i = 0; i < 10; i++) {
        show(rtc);
        pause_ms(1000);
    }

    // --- Trim the crystal ---
    // +12.2 ppm slows the clock by the nearest step (6 × 2.03 ppm = +12.21 ppm). Verify the
    // direction with a frequency counter on the 1 Hz output.
    rtc.setCalibration(12.2f);                                          // Set calibration, (ppm −126.5…+63.5) → bool
    out("calibration: %.2f ppm\n", (double)rtc.getCalibration());       // Read calibration, () → float ppm

    // --- 1 Hz calibration signal on IRQ for 5 s ---
    // Connect a frequency counter or scope to IRQ (pull-up to VCC). The 1 Hz output includes
    // the ppm adjustment; 512 Hz would not.
    rtc.setCalibrationOutput(1);                                        // Output test signal on IRQ, (hz 512|1|0=off) → bool
    pause_ms(5000);
    rtc.setCalibrationOutput(0);                                        // Turn the test signal off, (0) → bool

    // --- Optional: charge a supercap ---
#if SUPERCAP
    rtc.enableTrickleCharge();                                          // Enable trickle charger, (fetBypass=false) → void
    out("trickle charger enabled (supercap)\n");
#endif

    // --- Backup switchover ---
    // Manual step: disconnect VCC for a few seconds while VBACK (coin cell or supercap) stays
    // connected, then reconnect it. The clock keeps running; wait > 1 s after VCC returns
    // before trusting the registers.
    out("disconnect VCC briefly now, then reconnect it ...\n");
    pause_ms(16100);
    show(rtc);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, BQ32000Minimal::I2C_ADDRESS); // Create I²C connection, (hi2c, addr=0x68)
    BQ32000Full rtc(connection);                                        // Create BQ32000 Full driver, (connection)
    run(rtc);
    while (true) pause_ms(1000);
}
