#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include <math.h>
#include "TMP007.h"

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

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, TMP007Minimal::I2C_ADDRESS);

    // Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, OS in interrupt mode.
    // Warm the sensor with a finger to trigger it; then shutdown/wake and the
    // defaults (TOS 80 °C, THYS 75 °C) are restored.
    TMP007Full sensor(connection);                           // Create TMP007 Full driver, (connection)
    sensor.init();                                           // Check the device ID, () → bool

    char a[32], b[32], c[32];
    // --- Four averages (1.01 s), transient correction on ---
    sensor.setConversionRate(2);                             // Set conversion rate, (rate) → bool
    sensor.setTransientCorrection(true);                     // Set transient correction, (enable) → void
    P("conversion time %s s\n", fmt3(a, sizeof(a), sensor.conversionTime())); // Read conversion time, () → s

    // --- Object limits 20..40 C, interrupt mode, object high/low sources only ---
    sensor.setObjectLimits(20.0f, 40.0f);                    // Set object limits, (low, high) → void
    sensor.setDieLimits(-20.0f, 80.0f);                      // Set die limits, (low, high) → void
    sensor.setAlertMode(false);                              // Set alert mode, (comparator) → void
    sensor.enableInterrupt(TMP007Full::SOURCE_OBJECT_HIGH | TMP007Full::SOURCE_OBJECT_LOW); // Enable sources, (source) → bool

    // --- Monitor for 30 s ---
    for (int i = 0; i < 30; ++i) {
        while (!sensor.dataReady()) DELAY(50);               // Read conversion-ready flag, () → bool
        if (!sensor.dataValid()) {                           // Read data validity, () → bool
            P("invalid sample\n");
            continue;
        }
        float obj = sensor.objectTemperature();              // Read object temperature, () → °C
        float die = sensor.dieTemperature();                 // Read die temperature, () → °C
        float volts = sensor.sensorVoltage();                // Read thermopile voltage, () → V
        uint16_t status = sensor.readStatus();               // Read STATUS, () → uint16_t
        P("object %s C  die %s C  %s uV  status 0x%04X\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), die),
          fmt3(c, sizeof(c), volts * 1e6f), status);
        uint16_t flags = sensor.pollInterrupt();             // Poll STATUS, () → uint16_t
        if ((flags | status) & TMP007Full::SOURCE_OBJECT_HIGH) P("ALERT: object above limit, %s C\n", fmt3(a, sizeof(a), obj));
        if ((flags | status) & TMP007Full::SOURCE_OBJECT_LOW) P("ALERT: object below limit, %s C\n", fmt3(a, sizeof(a), obj));
    }

    // --- Comparator mode: 35 C high, 30 C low (hysteresis) ---
    sensor.setObjectLimits(30.0f, 35.0f);
    sensor.setAlertMode(true);                               // Set alert mode, (comparator) → void
    sensor.disableInterrupt(TMP007Full::SOURCE_OBJECT_HIGH | TMP007Full::SOURCE_OBJECT_LOW); // Disable sources, (source) → bool
    P("comparator mode\n");

    // --- Power down, then resume and reset ---
    sensor.powerDown();                                      // Power down, () → void
    DELAY(1000);
    sensor.powerUp();                                        // Power up, () → void
    sensor.reset();                                          // Reset, () → bool
    while (true) HAL_Delay(1000);
}
