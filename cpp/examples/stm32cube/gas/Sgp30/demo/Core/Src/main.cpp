#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Sgp30.h"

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

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, SGP30Minimal::ADDRESS);

    SGP30Full sensor(connection);                            // Create SGP30 driver, (connection)
    sensor.init();                                           // Read serial ID, Init_air_quality, () → bool

    // --- Identity and self-test ---
    // The serial ID and feature set identify the part. The self-test is a
    // production test that disturbs the air-quality algorithm, so the
    // algorithm is restarted right after it.
    uint64_t serial = 0;
    sensor.serial_id(serial);                                // Serial ID, (serial&) → bool
    printf("serial %04x%08lx, feature set 0x%04lx\r\n", (unsigned)(serial >> 32),
        (unsigned long)(serial & 0xFFFFFFFFUL), (long)sensor.feature_set());   // Feature set, () → int32_t
    bool passed = false;
    sensor.self_test(passed);                                // Self-test (220 ms), (passed&) → bool
    printf("self-test %s\r\n", passed ? "passed" : "failed");
    sensor.init_air_quality();                               // Init_air_quality, () → bool

    // --- Humidity compensation ---
    // The SGP30 wants absolute humidity (g/m³). Without a humidity sensor
    // this demo uses a fixed 50 %RH at 25 °C; with one, feed its values
    // every few seconds.
    float ah = sensor.set_humidity_from_rh(50.0f, 25.0f);    // Humidity from RH and T, (humidityRh, temperatureC) → float g/m³
    printf("absolute humidity %ld.%02ld g/m3\r\n", (long)ah, (long)(ah * 100) % 100);
    sensor.set_humidity(ah);                                 // Absolute humidity, (absoluteHumidityGM3) → bool

    // --- Air-quality monitor ---
    // The algorithm needs one measurement per second. The first 15 s are the
    // initialisation phase and return fixed 400 ppm / 0 ppb.
    for (int second = 0; second < 60; ++second) {
        SGP30Measurement m;
        if (sensor.read(m) && second % 10 == 0) {            // Measure air quality, (measurement&) → bool
            const char* label = m.tvoc_ppb < 220 ? "good" : m.tvoc_ppb < 660 ? "moderate"
                              : m.tvoc_ppb < 2200 ? "poor" : "unhealthy";
            printf("%2d s  CO2eq %5u ppm  TVOC %5u ppb (%s)\r\n", second,
                (unsigned)m.co2eq_ppm, (unsigned)m.tvoc_ppb, label);
        }
        HAL_Delay(1000);
    }
    printf("single values: CO2eq %ld ppm, TVOC %ld ppb\r\n",
        (long)sensor.read_co2eq(), (long)sensor.read_tvoc());   // CO₂eq, () → int32_t ppm / TVOC, () → int32_t ppb

    // --- Baseline persistence ---
    // The baseline holds what the algorithm learned. Save it regularly (the
    // Sensirion driver integration guide recommends hourly once the sensor
    // has run for 12 h) and restore it after Init_air_quality on the next
    // start-up.
    uint16_t co2eqBase = 0, tvocBase = 0;
    sensor.get_baseline(co2eqBase, tvocBase);                // Baseline, (co2eq&, tvoc&) → bool
    printf("baseline CO2eq 0x%04x, TVOC 0x%04x\r\n", (unsigned)co2eqBase, (unsigned)tvocBase);
    sensor.set_baseline(co2eqBase, tvocBase);                // Restore baseline, (co2eq, tvoc) → bool

    // --- Raw signals ---
    // H₂ and ethanol signals for verification: ln(c/c_ref) = (s_ref - s_out) / 512.
    uint16_t h2 = 0, ethanol = 0;
    sensor.read_raw(h2, ethanol);                            // Raw signals, (h2&, ethanol&) → bool
    printf("raw H2 %u, ethanol %u\r\n", (unsigned)h2, (unsigned)ethanol);

    // --- Raw command access ---
    printf("feature set via read_word: 0x%04lx\r\n", (long)sensor.read_word(0x202F));   // Raw read, (command) → int32_t
    const uint8_t humidityDefault[2] = {0x0B, 0x92};
    sensor.write_command(0x2061, humidityDefault, 2);        // Raw write, (command, data, len) → bool
    printf("humidity reset to the 11.57 g/m3 default\r\n");

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports
    // the general call, so it is skipped unless the SGP30 has its own bus.
    const bool dedicatedBus = false;
    if (dedicatedBus) {
        I2CConnectionSTM32Cube generalCall(&hi2c1, 0x00);
        sensor.soft_reset(generalCall);                      // General-call soft reset, (generalCall) → bool
        printf("soft reset done, algorithm restarted\r\n");
    } else {
        printf("soft reset skipped (shared bus)\r\n");
    }
    while (true) HAL_Delay(1000);
}
