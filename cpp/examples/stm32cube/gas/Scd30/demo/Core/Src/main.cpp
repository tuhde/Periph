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

static const char* classify(float co2) {
    if (co2 < 1000.0f) return "good";
    if (co2 <= 1500.0f) return "moderate";
    return "poor";
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x61);
    SCD30Full sensor(connection);                                  // Create SCD30 driver, (connection) → void
    sensor.init();                                                 // Read firmware/interval, start measuring, () → bool
    char x[24], y[24];
    SCD30Measurement m;

    /* --- Identity and settings ---
     * All settings live in the module's non-volatile memory; the driver does
     * not rewrite them on start-up, so this shows what earlier sessions left. */
    uint8_t major = 0, minor = 0;
    sensor.firmware_version(major, minor);                         // Firmware version, (major&, minor&) → bool
    bool asc = false;
    sensor.get_auto_calibration(asc);                              // ASC, (enabled&) → bool
    P("firmware %u.%u, interval %ld s, ASC %d, FRC %ld ppm, offset %s K, altitude %ld m\r\n", major, minor,
      (long)sensor.get_interval(), asc, (long)sensor.get_forced_calibration(),  // Measurement interval, () → int32_t s / FRC reference, () → int32_t ppm
      fix(x, 24, sensor.get_temperature_offset(), 2), (long)sensor.get_altitude());  // Temperature offset, () → float K / Altitude, () → int32_t m

    /* --- Room air-quality monitor ---
     * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
     * 1500 ppm it should be ventilated. A sample arrives every 2 s (15 × 2 s). */
    for (int i = 0; i < 15; i++) {
        if (sensor.read(m))                                        // Next sample, (measurement&) → bool
            P("CO2 %s ppm (%s)  %s C  %s %%RH\r\n", fix(x, 24, m.co2_ppm, 0), classify(m.co2_ppm),
              fix(y, 24, m.temperature_c, 2), fix(x, 24, m.humidity_rh, 1));
    }

    /* --- Self-heating compensation ---
     * The module warms itself by a few kelvin. The offset is subtracted from the
     * temperature, and the humidity is recomputed for the corrected temperature. */
    sensor.read(m);                                                // Next sample, (measurement&) → bool
    float oldOffset = sensor.get_temperature_offset();             // Temperature offset, () → float K
    sensor.set_temperature_offset(oldOffset + 2.0f);               // Temperature offset, (kelvin) → bool
    DELAY(4000);
    P("offset +2 K: %s C -> ", fix(x, 24, m.temperature_c, 2));
    P("%s C, ", fix(x, 24, sensor.read_temperature(), 2));         // Temperature of a fresh sample, () → float °C
    P("%s %%RH -> ", fix(x, 24, m.humidity_rh, 1));
    P("%s %%RH\r\n", fix(x, 24, sensor.read_humidity(), 1));         // Humidity of a fresh sample, () → float %RH
    sensor.set_temperature_offset(oldOffset);                      // Temperature offset, (kelvin) → bool

    /* --- Altitude and pressure compensation ---
     * CO₂ absorption depends on the air density. Give the altitude once, or the
     * current ambient pressure (in pascals) with every start. */
    int32_t oldAltitude = sensor.get_altitude();                   // Altitude compensation, () → int32_t m
    sensor.set_altitude(500);                                      // Altitude compensation, (metres) → bool
    P("altitude 500 m: CO2 %s ppm\r\n", fix(x, 24, sensor.read_co2(), 0));      // CO₂ of a fresh sample, () → float ppm
    sensor.start(95000);                                           // Start measuring, (pressurePa) → bool
    P("pressure 95000 Pa: CO2 %s ppm\r\n", fix(x, 24, sensor.read_co2(), 0));   // CO₂ of a fresh sample, () → float ppm
    sensor.start();                                                // Start measuring, (pressurePa=0) → bool
    if (oldAltitude >= 0) sensor.set_altitude((uint16_t)oldAltitude);  // Altitude compensation, (metres) → bool

    /* --- Automatic self-calibration ---
     * ASC learns the 400 ppm baseline from the lowest readings of the past days;
     * the sensor must see fresh air at least once a week. */
    sensor.set_auto_calibration(true);                             // ASC, (enabled) → bool
    bool ascNow = false;
    sensor.get_auto_calibration(ascNow);                           // ASC, (enabled&) → bool
    P("ASC on: %d\r\n", ascNow);
    sensor.set_auto_calibration(asc);                              // ASC, (enabled) → bool

    /* --- Data-ready, stop and start --- */
    bool ready = false;
    sensor.data_ready(ready);                                      // New sample available, (ready&) → bool
    P("data ready: %d\r\n", ready);
    sensor.stop();                                                 // Stop measuring, () → bool
    DELAY(3000);
    sensor.data_ready(ready);                                      // New sample available, (ready&) → bool
    P("stopped, data ready: %d\r\n", ready);
    sensor.start();                                                // Start measuring, (pressurePa=0) → bool
    for (int i = 0; i < 40 && sensor.data_ready(ready) && !ready; i++) DELAY(100);  // New sample available, (ready&) → bool
    if (sensor.read_measurement(m)) {                              // Current sample without waiting, (measurement&) → bool
        P("restarted: ");
        print_measurement(m);
    }

    /* --- Slower interval ---
     * A longer interval saves power; read() waits up to the interval plus 1 s. */
    sensor.set_interval(5);                                        // Measurement interval, (seconds) → bool
    P("interval %ld s: CO2 %s ppm\r\n", (long)sensor.get_interval(),  // Measurement interval, () → int32_t s
      fix(x, 24, sensor.read_co2(), 0));                           // CO₂ of a fresh sample, () → float ppm
    sensor.set_interval(2);                                        // Measurement interval, (seconds) → bool

    /* --- Forced recalibration ---
     * FRC sets the current reading to a known reference concentration. Only do
     * this with the sensor in reference gas (or fresh outdoor air) for at least
     * 2 minutes; it is skipped here. */
    const bool referenceGas = false;
    if (referenceGas) sensor.set_forced_calibration(420);         // Forced recalibration, (ppm 400–2000) → bool
    P("FRC reference %ld ppm (skipped)\r\n", (long)sensor.get_forced_calibration());  // FRC reference, () → int32_t ppm

    /* --- Raw commands and reset --- */
    int32_t raw = sensor.read_word(0x4600);                        // Raw read, (command) → int32_t
    P("raw interval word: %ld\r\n", (long)raw);
    if (raw >= 0) sensor.write_word(0x4600, (uint16_t)raw);        // Raw write, (command, value) → bool
    sensor.soft_reset();                                           // Soft reset, () → bool
    if (sensor.read(m)) {                                          // Next sample, (measurement&) → bool
        P("after reset: ");
        print_measurement(m);
    }
    while (1) {}
}
