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

static void run(BQ32000Full& rtc) {
    BQ32000Minimal::DateTime set = {2026, 11, 28, 6, 14, 30, 0};
    rtc.setDatetime(set);                                               // Write calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → bool
                                                                        // one 7-byte write; STOP = 0, OF = 0, century off
    BQ32000Minimal::DateTime dt;
    rtc.getDatetime(dt);                                                // Read calendar clock, () → DateTime
                                                                        // decodes the seven BCD registers 0x00–0x06
    bool failed = rtc.oscillatorFailed();                               // Query oscillator-fail flag, () → bool
                                                                        // true after the first power-up or a crystal dropout
    rtc.clearOscillatorFail();                                          // Clear oscillator-fail flag, () → void
                                                                        // read-modify-write of MINUTES bit 7
    rtc.stopOscillator();                                               // Stop the oscillator, () → void
                                                                        // STOP = 1, the clock no longer advances
    rtc.startOscillator();                                              // Start the oscillator, () → void
                                                                        // STOP = 0; 1 then 0 force-starts a fresh chip

    rtc.setCentury(true, 0);                                            // Write century bits, (enable, century=0) → void
                                                                        // CENT toggles when the year rolls 99 → 00
    bool centEn;
    uint8_t cent;
    rtc.getCentury(centEn, cent);                                       // Read century bits, () → (enabled, century_bit)

    rtc.setCalibration(12.2f);                                          // Set calibration, (ppm −126.5…+63.5) → bool
                                                                        // nearest step: CAL = 6, S = 0 → +12.21 ppm (slows the RTC)
    float ppm = rtc.getCalibration();                                   // Read calibration, () → float ppm

    rtc.setCalibrationOutput(1);                                        // Output test signal on IRQ, (hz 512|1|0=off) → bool
                                                                        // 1 Hz includes the ppm adjustment (SF key sequence for FTF)
    rtc.setCalibrationOutput(0);                                        // Turn the test signal off, (0) → bool
    rtc.setIrq(true);                                                   // Drive IRQ as a level, (level) → void
                                                                        // FT = 0, OUT = 1: open drain released (pull-up to VCC)

    rtc.enableTrickleCharge(false);                                     // Enable trickle charger, (fetBypass=false) → void
                                                                        // supercap only — never with a primary coin cell
    rtc.disableTrickleCharge();                                         // Disable trickle charger, () → void
                                                                        // TCHE = 0xA, TCH2 = 0, TCFE = 0

    int cfg1 = rtc.readRegister(0x07);                                  // Read raw register, (reg 0x00–0x09) → int (-1 out of range)
    rtc.writeRegister(0x07, (uint8_t)cfg1);                             // Write raw register, (reg 0x00–0x09, value) → bool
                                                                        // reserved bits of 0x08/0x09 are preserved

    print_dt(dt);
    out("oscillator_failed=%d century=(%d, %u) calibration %.2f ppm CAL_CFG1=0x%02X\n",
        failed ? 1 : 0, centEn ? 1 : 0, (unsigned)cent, (double)ppm, cfg1);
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
