#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Sps30.h"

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

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, SPS30Minimal::ADDRESS);

    SPS30Full sensor(connection);                            // Create SPS30 driver, (connection)
    // The module has the fixed address 0x69; SEL must be tied to GND before power-up.
    sensor.init();                                           // Read article code, start measurement, () → bool
    // Article code as presence check, then Start Measurement (0x0010); the fan starts.

    char text[33];
    char a[16], b[16], c[16], d[16], e[16];
    sensor.article_code(text, sizeof(text));                 // Article code, (buf, len) → bool
    // Pointer 0xD025, up to 32 ASCII characters, CRC-checked, zero terminated.
    P("article code %s\r\n", text);
    sensor.serial_number(text, sizeof(text));                // Serial number, (buf, len) → bool
    // Pointer 0xD033, up to 32 ASCII characters.
    P("serial number %s\r\n", text);
    bool ready = false;
    sensor.data_ready(ready);                                // Data-ready flag, (ready&) → bool
    // Pointer 0x0202; set once per second in measurement mode.
    P("data ready %d\r\n", ready ? 1 : 0);
    SPS30Mass mass;
    if (sensor.read(mass)) {                                 // Mass concentrations, (mass&) → bool µg/m³
        // Polls the data-ready flag every 100 ms (up to 4 s), then reads 0x0300.
        P("PM1.0 %s  PM2.5 %s  PM4.0 %s  PM10 %s ug/m3\r\n", fix(a, 16, mass.pm1_0, 1), fix(b, 16, mass.pm2_5, 1),
          fix(c, 16, mass.pm4_0, 1), fix(d, 16, mass.pm10, 1));
    }
    SPS30Measurement all;
    if (sensor.read_all(all)) {                              // All ten values, (measurement&) → bool µg/m³, 1/cm³, µm
        // Mass concentrations, number concentrations and the typical particle size.
        P("PM2.5 %s ug/m3  NC10 %s 1/cm3  size %s um\r\n", fix(a, 16, all.pm2_5, 1), fix(b, 16, all.nc10, 1),
          fix(c, 16, all.typical_size_um, 2));
    }
    SPS30NumberConcentration n;
    if (sensor.read_number_concentration(n)) {               // Number concentrations, (bins&) → bool 1/cm³
        // Cumulative bins from 0.3 µm up to 0.5, 1.0, 2.5, 4.0 and 10 µm.
        P("per cm3: %s %s %s %s %s\r\n", fix(a, 16, n.nc0_5, 1), fix(b, 16, n.nc1_0, 1), fix(c, 16, n.nc2_5, 1),
          fix(d, 16, n.nc4_0, 1), fix(e, 16, n.nc10, 1));
    }
    uint32_t interval = 0;
    sensor.get_cleaning_interval(interval);                  // Auto-cleaning interval, (seconds&) → bool s
    // Pointer 0x8004; default 604800 s (7 days), 0 = disabled.
    P("cleaning interval %lu s\r\n", (unsigned long)interval);
    sensor.set_cleaning_interval(604800);                    // Set auto-cleaning interval, (seconds) → bool
    // Stored permanently in non-volatile memory; call rarely.
    sensor.start_fan_cleaning();                             // Manual fan cleaning, () → bool
    // Pointer 0x5607, measurement mode only; blocks for the 10 s cleaning.
    P("raw word 0x%04lx\r\n", (unsigned long)sensor.read_word(0x0202));   // Raw read, (pointer) → int32_t
    // Sets the pointer and reads one CRC-checked word (-1 on failure).
    sensor.write_command(0x0104);                            // Raw write, (pointer, data=nullptr, len=0) → bool
    // Pointer plus data words; the driver appends a CRC to every word (here: Stop Measurement).
    sensor.start();                                          // Start measurement, () → bool
    // Pointer 0x0010 with argument 0x03 0x00; the fan starts.
    sensor.stop();                                           // Stop measurement, () → bool
    // Pointer 0x0104; back to Idle mode (fan off, < 8 mA).
    sensor.reset();                                          // Software reset, () → bool
    // Pointer 0xD304, waits 100 ms; the module comes back in Idle mode.
    P("last error %d\r\n", sensor.last_error());              // Reason of the last failure, () → int
    // 0 = none, otherwise one of the ERR_* values.
    while (true) HAL_Delay(1000);
}
