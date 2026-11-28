#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Scd30.h"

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

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) HAL_Delay(ms)

// Formats v with `dec` decimals (0–2) using integers only (no %f on AVR / printk).
static const char* fix(char* buf, size_t n, float v, int dec) {
    long scale = dec == 2 ? 100 : dec == 1 ? 10 : 1;
    long x = (long)(v * scale + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    if (dec == 0) snprintf(buf, n, "%s%ld", sign, x);
    else snprintf(buf, n, dec == 2 ? "%s%ld.%02ld" : "%s%ld.%01ld", sign, x / scale, x % scale);
    return buf;
}

static void print_measurement(const SCD30Measurement& m) {
    char c[24], t[24], h[24];
    P("CO2 %s ppm  %s C  %s %%RH\r\n", fix(c, 24, m.co2_ppm, 0), fix(t, 24, m.temperature_c, 2),
      fix(h, 24, m.humidity_rh, 1));
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x61);
    SCD30Full sensor(connection);                                  // Create SCD30 driver, (connection) → void
    // No bus access yet; the bus must support clock stretching (≤ 100 kHz).
    sensor.init();                                                 // Read firmware/interval, start measuring, () → bool
    // Starts the continuous measurement without pressure compensation; stored settings are kept.
    uint8_t major = 0, minor = 0;
    sensor.firmware_version(major, minor);                         // Firmware version, (major&, minor&) → bool
    // Command 0xD100.
    P("firmware %u.%u\r\n", major, minor);

    SCD30Measurement m;
    char x[24];
    if (sensor.read(m)) print_measurement(m);                      // Next sample, (measurement&) → bool
    // Polls the data-ready status, then reads 18 bytes with six CRCs.
    P("CO2 %s ppm\r\n", fix(x, 24, sensor.read_co2(), 0));           // CO₂ of a fresh sample, () → float ppm
    // Each single-value call waits for its own sample (one interval); NAN on failure.
    P("%s C\r\n", fix(x, 24, sensor.read_temperature(), 2));         // Temperature of a fresh sample, () → float °C
    // The temperature offset has already been subtracted.
    P("%s %%RH\r\n", fix(x, 24, sensor.read_humidity(), 1));         // Humidity of a fresh sample, () → float %RH
    // Compensated for the temperature offset.
    bool ready = false;
    sensor.data_ready(ready);                                      // New sample available, (ready&) → bool
    // Command 0x0202; usually false right after a read.
    P("data ready %d\r\n", ready);
    if (sensor.read_measurement(m)) print_measurement(m);          // Current sample without waiting, (measurement&) → bool
    // Call after data_ready(); otherwise the values may be stale.

    sensor.stop();                                                 // Stop measuring, () → bool
    // Command 0x0104.
    sensor.start(101325);                                          // Start measuring, (pressurePa=0 or 70000–140000) → bool
    // Pressure compensation with 1013 mbar; overrides the altitude until the next start.
    sensor.start();                                                // Start measuring, (pressurePa=0) → bool
    // 0 switches the pressure compensation off again.

    sensor.set_interval(5);                                        // Measurement interval, (seconds 2–1800) → bool
    // Stored in non-volatile memory; read() waits up to the interval plus 1 s.
    P("interval %ld s\r\n", (long)sensor.get_interval());           // Measurement interval, () → int32_t s
    // 5.
    sensor.set_interval(2);                                        // Measurement interval, (seconds 2–1800) → bool
    // Back to the default.
    sensor.set_auto_calibration(false);                            // Automatic self-calibration, (enabled) → bool
    // ASC needs fresh air (≈ 400 ppm) regularly; off is the module default.
    bool asc = false;
    sensor.get_auto_calibration(asc);                              // Automatic self-calibration, (enabled&) → bool
    // false.
    P("ASC %d\r\n", asc);
    P("FRC %ld ppm\r\n", (long)sensor.get_forced_calibration());    // FRC reference, () → int32_t ppm
    // 400 unless a forced recalibration was applied.
    // sensor.set_forced_calibration(420);                         // Forced recalibration, (ppm 400–2000) → bool
    // Only at a known reference concentration after ≥ 2 minutes of stable measurement.
    sensor.set_temperature_offset(1.5f);                           // Temperature offset, (kelvin 0–655.35) → bool
    // Compensates self-heating; sent in 0.01 K units.
    P("offset %s K\r\n", fix(x, 24, sensor.get_temperature_offset(), 2));  // Temperature offset, () → float K
    // 1.50.
    sensor.set_altitude(250);                                      // Altitude compensation, (metres) → bool
    // Used while no pressure is given to start().
    P("altitude %ld m\r\n", (long)sensor.get_altitude());           // Altitude compensation, () → int32_t m
    // 250.

    P("raw 0x%04lX\r\n", (long)sensor.read_word(0x4600));            // Raw read, (command) → int32_t
    // Writes the command, waits 3 ms, reads one word and checks its CRC.
    sensor.write_word(0x4600, 2);                                  // Raw write, (command, value) → bool
    // Appends the argument and its CRC.
    sensor.soft_reset();                                           // Soft reset, () → bool
    // Waits 2 s and restarts the measurement; stored settings survive.
    if (sensor.read(m)) print_measurement(m);                      // Next sample, (measurement&) → bool
    // First sample after the reset.
    P("done (error %d)\r\n", sensor.last_error());                  // Reason of the last failure, () → int
    // 0 when the last call succeeded.
    while (1) {}
}
