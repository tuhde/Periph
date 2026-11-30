#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Scd41.h"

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

static void print_measurement(const SCD41Measurement& m) {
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
    I2CConnectionSTM32Cube connection(&hi2c1, 0x62);
    SCD41Full sensor(connection);                                  // Create SCD41 driver, (connection) → void
    sensor.init();                                                 // Stop, read serial, start periodic, () → bool
    char x[24], y[24];
    SCD41Measurement m;

    /* --- Identity and settings ---
     * Settings live in RAM until persist_settings(); after power-up they are the
     * EEPROM values (factory: offset 4 K, altitude 0 m, ASC on). */
    uint64_t serial = 0;
    sensor.serial_number(serial);                                  // Serial number, (serial&) → bool
    bool asc = false;
    sensor.get_auto_calibration(asc);                              // ASC, (enabled&) → bool
    P("serial %04lX%08lX, offset %s K, altitude %ld m, ASC %d\r\n",
      (unsigned long)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFu),
      fix(x, 24, sensor.get_temperature_offset(), 2),             // Temperature offset, () → float K
      (long)sensor.get_altitude(), asc);                           // Altitude, () → int32_t m

    /* --- Room air-quality monitor ---
     * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
     * 1500 ppm it should be ventilated. A sample arrives every 5 s (6 × 5 s). */
    for (int i = 0; i < 6; i++) {
        if (sensor.read(m))                                        // Next sample, (measurement&) → bool
            P("CO2 %s ppm (%s)  %s C  %s %%RH\r\n", fix(x, 24, m.co2_ppm, 0), classify(m.co2_ppm),
              fix(y, 24, m.temperature_c, 2), fix(x, 24, m.humidity_rh, 1));
    }

    /* --- Self-heating compensation ---
     * The offset is subtracted from the temperature and the humidity is
     * recomputed; CO₂ is not affected. Every setting change costs one sample
     * because the sensor has to be stopped (500 ms) and restarted. */
    sensor.read(m);                                                // Next sample, (measurement&) → bool
    float oldOffset = sensor.get_temperature_offset();             // Temperature offset, () → float K
    sensor.set_temperature_offset(oldOffset + 4.0f);               // Temperature offset, (kelvin) → bool
    P("offset +4 K: %s C -> ", fix(x, 24, m.temperature_c, 2));
    P("%s C, ", fix(x, 24, sensor.read_temperature(), 2));         // Temperature of a fresh sample, () → float °C
    P("%s %%RH -> ", fix(x, 24, m.humidity_rh, 1));
    P("%s %%RH\r\n", fix(x, 24, sensor.read_humidity(), 1));         // Humidity of a fresh sample, () → float %RH
    sensor.set_temperature_offset(oldOffset);                      // Temperature offset, (kelvin) → bool

    /* --- Altitude and pressure compensation ---
     * CO₂ absorption depends on the air density. Give the altitude once (idle
     * only), or feed the current ambient pressure in pascals at any time. */
    int32_t oldAltitude = sensor.get_altitude();                   // Altitude, () → int32_t m
    sensor.set_altitude(500);                                      // Altitude, (metres) → bool
    P("altitude 500 m: CO2 %s ppm\r\n", fix(x, 24, sensor.read_co2(), 0));      // CO₂ of a fresh sample, () → float ppm
    sensor.set_ambient_pressure(95000);                            // Ambient pressure, (pressurePa) → bool
    P("pressure 95000 Pa: CO2 %s ppm\r\n", fix(x, 24, sensor.read_co2(), 0));   // CO₂ of a fresh sample, () → float ppm
    if (oldAltitude >= 0) sensor.set_altitude((uint16_t)oldAltitude);  // Altitude, (metres) → bool

    /* --- Data-ready --- */
    bool ready = false;
    sensor.data_ready(ready);                                      // New sample available, (ready&) → bool
    P("data ready: %d\r\n", ready);
    for (int i = 0; i < 60 && sensor.data_ready(ready) && !ready; i++) DELAY(100);  // New sample available, (ready&) → bool
    if (sensor.read_measurement(m)) {                              // Sample without waiting, (measurement&) → bool
        P("sample: ");
        print_measurement(m);
    }

    /* --- Low-power periodic mode ---
     * About one sample every 30 s at 3.2 mA instead of 15 mA average. */
    sensor.stop_periodic();                                        // Stop measuring, () → bool
    sensor.start_low_power_periodic();                             // Low-power periodic mode, () → bool
    if (sensor.read(m)) {                                          // Next sample, (measurement&) → bool
        P("low power: ");
        print_measurement(m);
    }
    sensor.start_periodic();                                       // Standard periodic mode, () → bool

    /* --- Single-shot mode ---
     * The SCD41 can also measure on demand: the sensor idles between shots,
     * which is how battery devices reach 0.45 mA average with one shot every
     * 5 minutes. A CO2 shot takes 5 s, a temperature/humidity-only shot
     * 50 ms. The first two readings after power-up are discarded. */
    SCD41Measurement periodic = m;
    sensor.stop_periodic();                                        // Stop measuring, () → bool
    for (int i = 0; i < 2; i++) sensor.measure_single_shot(m);     // Single-shot measurement, (measurement&) → bool
    if (sensor.measure_single_shot(m)) {                           // Single-shot measurement, (measurement&) → bool
        P("single shot: ");
        print_measurement(m);
        P("periodic:    ");
        print_measurement(periodic);
    }
    float shotT = 0.0f, shotRh = 0.0f;
    if (sensor.measure_single_shot_rht_only(shotT, shotRh)) {      // Single-shot T/RH only, (temperatureC&, humidityRh&) → bool
        P("RHT-only shot: ");
        print_measurement({0.0f, shotT, shotRh});
    }
    sensor.start_periodic();                                       // Standard periodic mode, () → bool

    /* --- Automatic self-calibration ---
     * ASC learns the 400 ppm baseline from the lowest readings of the past
     * week; in rooms that never see fresh air, disable it and use FRC. */
    sensor.set_auto_calibration(false);                            // ASC, (enabled) → bool
    bool ascNow = true;
    sensor.get_auto_calibration(ascNow);                           // ASC, (enabled&) → bool
    P("ASC off: %d\r\n", !ascNow);
    sensor.set_auto_calibration(asc);                              // ASC, (enabled) → bool

    /* --- Persisting settings ---
     * Settings are lost at power-off unless stored; the EEPROM endures at
     * least 2000 writes, so this is skipped by default. */
    const bool persist = false;
    if (persist) sensor.persist_settings();                        // Store settings in the EEPROM, () → bool
    P("persist_settings skipped\r\n");

    /* --- Forced recalibration ---
     * FRC sets the current reading to a known reference concentration. Only do
     * this after > 3 minutes in reference gas (or fresh outdoor air); skipped. */
    const bool referenceGas = false;
    int32_t correction = 0;
    if (referenceGas && sensor.force_recalibration(420, correction))  // Forced recalibration, (ppm, correction&) → bool
        P("FRC correction %ld ppm\r\n", (long)correction);
    P("forced recalibration skipped\r\n");
    const bool factoryReset = false;
    if (factoryReset) sensor.factory_reset();                      // Factory reset, () → bool

    /* --- Self test, raw access and reinit --- */
    bool ok = false;
    sensor.self_test(ok);                                          // Self test (10 s), (ok&) → bool
    P("self test ok: %d\r\n", ok);
    P("raw data-ready word: 0x%04lX\r\n", (long)sensor.read_word(0xE4B8));  // Raw read, (command) → int32_t
    sensor.write_word(0xE000, 1013);                               // Raw write, (command, value) → bool
    sensor.reinit();                                               // Reload settings from the EEPROM, () → bool
    if (sensor.read(m)) {                                          // Next sample, (measurement&) → bool
        P("after reinit: ");
        print_measurement(m);
    }
    while (1) {}
}
