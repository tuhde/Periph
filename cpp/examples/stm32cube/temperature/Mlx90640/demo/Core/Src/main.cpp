#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include <math.h>
#include "Mlx90640.h"
#include "OutputPinSTM32Cube.h"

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
    hi2c1.Init.ClockSpeed      = 400000;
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

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

// Minimum, maximum and hotspot index of the valid pixels.
static void stats(const float* frame, float& lo, float& hi, int& hot) {
    lo = 1e9f; hi = -1e9f; hot = 0;
    for (int p = 0; p < 768; p++) {
        float t = frame[p];
        if (t != t) continue;
        if (t < lo) lo = t;
        if (t > hi) { hi = t; hot = p; }
    }
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Mlx90640Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

    static Mlx90640Full sensor(connection);                  // Create MLX90640 Full driver, (connection with 2-byte register address)
    sensor.init();                                           // Read the EEPROM calibration, () → bool

    static float frame[Mlx90640Minimal::PIXELS];
    static int16_t raw[Mlx90640Minimal::RAM_WORDS];
    static const char BANDS[] = " .:-=+*#";
    char a[16], b[16];
    float lo, hi;
    int hot;

    // --- Camera setup: 4 Hz per subpage, defaults otherwise ---
    sensor.setRefreshRate(4.0f);                             // Set refresh rate, (hertz) → bool
    P("refresh %s Hz, %u bit\r\n", fmt3(a, sizeof(a), sensor.getRefreshRate()), sensor.getResolution());  // Read refresh rate, () → float Hz; Read ADC resolution, () → uint8_t bits
    uint16_t bad[8];
    uint16_t nBad = sensor.badPixels(bad, 8);                // List bad pixels, (out, capacity) → uint16_t count
    for (uint16_t k = 0; k < nBad && k < 8; k++) P("bad pixel %u\r\n", bad[k]);
    sensor.correctBadPixels(true);                           // Enable bad-pixel correction, (on) → void

    // --- Thermal camera: one frame per second for 20 s ---
    for (int i = 0; i < 20; ++i) {
        if (!sensor.readFrame(frame)) continue;              // Read frame, (float[768]) → bool
        stats(frame, lo, hi, hot);
        float span = hi - lo > 0 ? hi - lo : 1.0f;
        char line[33];
        for (int r = 0; r < 24; r++) {
            for (int c = 0; c < 32; c++) {
                float t = frame[r * 32 + c];
                int band = t != t ? -1 : (int)((t - lo) / span * 8);
                line[c] = band < 0 ? '?' : BANDS[band > 7 ? 7 : band];
            }
            line[32] = 0;
            P("%s\r\n", line);
        }
        P("min %s C  max %s C  hotspot row %d column %d\r\n", fmt3(a, sizeof(a), lo), fmt3(b, sizeof(b), hi), hot / 32, hot % 32);
        P("ambient %s C\r\n", fmt3(a, sizeof(a), sensor.readAmbient()));  // Read ambient, () → float °C
        DELAY(500);
    }

    // --- Emissivity: 1.0 → 0.95 raises the computed temperatures ---
    float centre = sensor.readPixel(12, 16);                 // Read pixel, (row, column) → float °C
    sensor.setEmissivity(0.95f);                             // Set emissivity, (epsilon) → bool
    sensor.setReflectedTemperature(NAN);                     // Set reflected temperature, (celsius) → void (NAN = Ta − 8 °C)
    sensor.readFrame(frame);                                 // Read frame, (float[768]) → bool
    P("centre: eps 1.0 %s C, eps %s %s C\r\n", fmt3(a, sizeof(a), centre), fmt3(b, sizeof(b), sensor.getEmissivity()),
      fmt3(a, sizeof(a), sensor.readPixel(12, 16)));        // Read emissivity, () → float; Read pixel, (row, column) → float °C
    sensor.setEmissivity(1.0f);                              // Set emissivity, (epsilon) → bool

    // --- 16-bit resolution and subpage 0 only ---
    sensor.setResolution(16);                                // Set ADC resolution, (bits) → bool
    sensor.setSubpageMode(Mlx90640SubpageMode::SUBPAGE0);    // Set subpage mode, (mode) → bool
    sensor.clearDataReady();                                 // Clear new_data, () → bool
    while (!sensor.dataReady()) DELAY(10);                   // Read new_data, () → bool
    int sp = sensor.readSubpage(frame);                      // Read subpage, (float[768]) → int subpage
    P("subpage %d at 16 bit: centre %s C\r\n", sp, fmt3(a, sizeof(a), frame[12 * 32 + 16]));
    sensor.readRaw(raw);                                     // Read raw RAM, (int16_t[832]) → bool
    P("raw Ta_PTAT %d VDDpix %d\r\n", raw[800], raw[810]);

    // --- Step mode trigger and raw register access ---
    sensor.stepMeasurement();                                // Start step measurement, () → bool
    P("status 0x%04X\r\n", sensor.readRegister(0x8000));     // Read register, (address) → uint16_t

    // --- Restore the defaults: chess pattern, alternating subpages, 18 bit, 2 Hz ---
    sensor.setChessMode(true);                               // Set reading pattern, (chess) → bool
    sensor.setSubpageMode(Mlx90640SubpageMode::ALTERNATE);   // Set subpage mode, (mode) → bool
    sensor.setResolution(18);                                // Set ADC resolution, (bits) → bool
    uint16_t control = sensor.readRegister(0x800D);          // Read register, (address) → uint16_t
    sensor.writeRegister(0x800D, (uint16_t)((control & ~0x0380) | (2 << 7)));  // Write register, (address, value) → bool
    P("restored %s Hz\r\n", fmt3(a, sizeof(a), sensor.getRefreshRate()));  // Read refresh rate, () → float Hz

    // --- Skipped: writes the EEPROM (about 10 write cycles) ---
    // sensor.setI2cAddress(0x34, true);                     // Program I²C address, (address, allowEepromWrite) → bool
    while (true) HAL_Delay(1000);
}
