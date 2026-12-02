#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Sgp40.h"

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
    I2CConnectionSTM32Cube connection(&hi2c1, SGP40Minimal::ADDRESS);

    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    // --- Identity and self-test ---
    uint64_t serial = 0;
    sensor.serial_number(serial);                            // Serial number, (serial&) → bool
    printf("serial %04x%08lx\r\n", (unsigned)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFUL));
    bool passed = false;
    sensor.self_test(passed);                                // Self-test (320 ms), (passed&) → bool
    printf("self-test %s\r\n", passed ? "passed" : "failed");

    // --- VOC index monitor ---
    // The Gas Index Algorithm needs one sample per second. The VOC Index stays 0
    // during the 45 s blackout, then settles around 100 in clean indoor air.
    printf("--- default compensation (50 %%RH, 25 C) ---\r\n");
    for (int second = 0; second < 90; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printf("%3d s  raw %5u  VOC index %3ld\r\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        HAL_Delay(1000);
    }

    // --- Live compensation ---
    // Feed the values of a humidity sensor (fixed numbers here) for accurate results.
    sensor.set_compensation(40.0f, 22.0f);                   // Store compensation, (humidityRh, temperatureC) → void
    uint16_t raw = 0;
    sensor.read_raw(raw);                                    // Raw signal, (raw&) → bool
    printf("raw with live compensation: %u\r\n", (unsigned)raw);
    sensor.read_raw(raw, 60.0f, 24.0f);                      // Raw signal with explicit values, (raw&, humidityRh, temperatureC) → bool
    printf("raw with explicit values: %u\r\n", (unsigned)raw);
    int32_t index = 0;
    sensor.read_voc_index(index);                            // VOC Index, (index&) → bool
    printf("index: %ld\r\n", (long)index);

    // --- VOC event ---
    // Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops
    // and the VOC Index rises above 100.
    printf("--- VOC event: bring a marker pen near the sensor ---\r\n");
    for (int second = 0; second < 30; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printf("%3d s  raw %5u  VOC index %3ld\r\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        HAL_Delay(1000);
    }

    // --- Back to defaults, heater off and on ---
    sensor.clear_compensation();                             // Default compensation, () → void
    sensor.heater_off();                                     // Heater off, () → bool
    HAL_Delay(2000);
    SGP40Measurement m;
    sensor.read(m);                                          // Measure VOC signal (restarts the hotplate), (measurement&) → bool
    printf("after heater off: raw %u\r\n", (unsigned)m.voc_raw);

    // --- Algorithm reset ---
    sensor.reset_algorithm();                                // Reset the algorithm, () → void
    printf("--- after reset_algorithm: the blackout restarts (index 0 for 45 s) ---\r\n");
    for (int second = 0; second < 50; ++second) {
        SGP40Measurement m;
        if (sensor.read(m) && second % 5 == 0) {             // Measure VOC signal, (measurement&) → bool
            printf("%3d s  raw %5u  VOC index %3ld\r\n", second, (unsigned)m.voc_raw, (long)m.voc_index);
        }
        HAL_Delay(1000);
    }

    // --- Raw command access ---
    printf("serial word 0 via read_word: 0x%04lx\r\n", (long)sensor.read_word(0x3682));   // Raw read, (command) → int32_t
    sensor.write_command(0x3615);                            // Raw write, (command, data, len) → bool
    printf("heater switched off via write_command\r\n");

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports
    // the general call, so it is skipped unless the SGP40 has its own bus.
    const bool dedicatedBus = false;
    if (dedicatedBus) {
        I2CConnectionSTM32Cube generalCall(&hi2c1, 0x00);
        sensor.soft_reset(generalCall);                      // General-call soft reset, (generalCall) → bool
        printf("soft reset done, algorithm cleared\r\n");
    } else {
        printf("soft reset skipped (shared bus)\r\n");
    }
    while (true) HAL_Delay(1000);
}
