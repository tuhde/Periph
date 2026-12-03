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
    char text[33];
    char a[16], b[16], c[16], d[16], e[16];

    // --- Identity and configuration ---
    // The article code doubles as the presence check; the cleaning interval is
    // stored in the module (default 7 days).
    if (!sensor.init()) {                                    // Read article code, start measurement, () → bool
        P("SPS30 not found (error %d)\r\n", sensor.last_error()); // Reason of the last failure, () → int
    }
    sensor.article_code(text, sizeof(text));                 // Article code, (buf, len) → bool
    P("article code  %s\r\n", text);
    sensor.serial_number(text, sizeof(text));                // Serial number, (buf, len) → bool
    P("serial number %s\r\n", text);
    uint32_t interval = 0;
    sensor.get_cleaning_interval(interval);                  // Auto-cleaning interval, (seconds&) → bool s
    P("cleaning every %lu s\r\n", (unsigned long)interval);

    // --- Dust monitor: 30 s of samples ---
    // init() started the measurement; the fan needs < 8 s before the values are
    // valid. One sample per second, printed every 2 s with a PM2.5 band.
    sensor.start();                                          // Start measurement, () → bool
    for (int i = 0; i < 15; ++i) {
        SPS30Measurement v;
        if (!sensor.read_all(v)) continue;                   // All ten values, (measurement&) → bool µg/m³, 1/cm³, µm
        const char* band = v.pm2_5 < 12.0f ? "good" : v.pm2_5 < 35.0f ? "moderate"
                         : v.pm2_5 < 55.0f ? "unhealthy for sensitive groups" : "unhealthy";
        P("PM1.0 %s  PM2.5 %s  PM4.0 %s  PM10 %s ug/m3  size %s um  -> %s\r\n", fix(a, 16, v.pm1_0, 1),
          fix(b, 16, v.pm2_5, 1), fix(c, 16, v.pm4_0, 1), fix(d, 16, v.pm10, 1), fix(e, 16, v.typical_size_um, 2), band);
        SPS30Mass m;
        if (sensor.read(m)) {                                // Mass concentrations, (mass&) → bool µg/m³
            P("mass only: PM2.5 %s ug/m3\r\n", fix(a, 16, m.pm2_5, 1));
        }
    }

    // --- Particle counts ---
    // The number-concentration bins are cumulative: nc2_5 counts every particle
    // from 0.3 µm to 2.5 µm, so the values never decrease from left to right.
    SPS30NumberConcentration n;
    if (sensor.read_number_concentration(n)) {               // Number concentrations, (bins&) → bool 1/cm³
        P("per cm3: <0.5 %s  <1.0 %s  <2.5 %s  <4.0 %s  <10 %s\r\n", fix(a, 16, n.nc0_5, 1), fix(b, 16, n.nc1_0, 1),
          fix(c, 16, n.nc2_5, 1), fix(d, 16, n.nc4_0, 1), fix(e, 16, n.nc10, 1));
    }

    // --- Manual fan cleaning ---
    // The fan runs at full speed for 10 s and the values are not updated; the
    // call blocks for that time, so no output is printed meanwhile.
    P("fan cleaning (10 s) ...\r\n");
    sensor.start_fan_cleaning();                             // Manual fan cleaning, () → bool
    bool ready = false;
    for (int i = 0; i < 20 && sensor.data_ready(ready) && !ready; ++i) {   // Data-ready flag, (ready&) → bool
        DELAY(200);
    }
    SPS30Mass after;
    if (sensor.read(after)) {                                // Mass concentrations, (mass&) → bool µg/m³
        P("after cleaning: PM2.5 %s ug/m3\r\n", fix(a, 16, after.pm2_5, 1));
    }

    // --- Auto-cleaning interval ---
    // PERMANENT WRITE: the interval lives in non-volatile memory, so it is set
    // to 4 days and restored right away. A read returns the old value until the
    // next start or reset.
    uint32_t old = 0;
    if (sensor.get_cleaning_interval(old)) {                 // Auto-cleaning interval, (seconds&) → bool s
        sensor.set_cleaning_interval(4UL * 24UL * 3600UL);   // Set auto-cleaning interval, (seconds) → bool
        sensor.set_cleaning_interval(old);                   // Set auto-cleaning interval, (seconds) → bool
        P("cleaning interval restored to %lu s\r\n", (unsigned long)old);
    }

    // --- Raw pointer access ---
    // read_word / write_command handle the CRCs; here the data-ready flag and a
    // Stop Measurement command.
    P("raw data-ready word 0x%04lx\r\n", (unsigned long)sensor.read_word(0x0202));   // Raw read, (pointer) → int32_t
    sensor.write_command(0x0104);                            // Raw write, (pointer, data=nullptr, len=0) → bool

    // --- Idle mode and reset ---
    // Stopped, the module draws < 8 mA and the fan rests; the data-ready flag
    // stays clear. reset() returns to the power-on state (Idle mode).
    sensor.stop();                                           // Stop measurement, () → bool
    DELAY(2000);
    sensor.data_ready(ready);                                // Data-ready flag, (ready&) → bool
    P("data ready while idle: %d\r\n", ready ? 1 : 0);
    sensor.reset();                                          // Software reset, () → bool
    P("reset done, module idle\r\n");
    while (true) HAL_Delay(1000);
}
