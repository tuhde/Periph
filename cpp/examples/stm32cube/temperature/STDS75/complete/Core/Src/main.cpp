#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "STDS75.h"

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
    I2CConnectionSTM32Cube connection(&hi2c1, STDS75Minimal::I2C_ADDRESS);

    STDS75Full sensor(connection);                            // Create STDS75 Full driver, (connection)
    sensor.init();                                           // Initialise, () → void
    // Reads CONF once into a shadow copy; later changes are read-modify-write on it.

    char a[32];
    float t = sensor.readTemperature();                      // Read temperature, () → °C
    // TEMP register, two's-complement word / 256.
    P("temperature %s C\r\n", fmt3(a, sizeof(a), t));
    P("raw %d\r\n", (int)sensor.readRaw());                    // Read raw count, () → int16_t
    // Signed 16-bit value; temperature = raw / 256 °C.

    P("config 0x%02X\r\n", sensor.readConfig());               // Read CONF, () → uint8_t
    // Reset value 0x00; also refreshes the shadow copy.
    sensor.writeConfig(0x00);                                // Write CONF, (value) → void
    // Bits 7:5 are reserved and forced to 0.

    sensor.setTos(30.0f);                                    // Set TOS, (celsius) → void
    // Rounded to 0.0625 °C, clamped to -55..+125 °C.
    sensor.setThys(28.0f);                                  // Set THYS, (celsius) → void
    // Same 9-bit coding as TOS.
    P("TOS %s C\r\n", fmt3(a, sizeof(a), sensor.getTos()));    // Read TOS, () → °C
    // 12 bits in bits 15:4, 0.0625 °C per LSB.
    P("THYS %s C\r\n", fmt3(a, sizeof(a), sensor.getThys())); // Read THYS, () → °C
    // 12 bits in bits 15:4, 0.0625 °C per LSB.

    sensor.setResolution(12);                                // Set resolution, (bits) → bool
    // RC1:RC0, 9..12 bits (LSB 0.5 .. 0.0625 °C)
    P("resolution %d\r\n", (int)sensor.getResolution());       // Read resolution, () → uint8_t
    P("conversion time %s s\r\n", fmt3(a, sizeof(a), sensor.conversionTime())); // Read conversion time, () → s
    // 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
    sensor.setResolution(9);                                 // Set resolution, (bits) → bool

    sensor.setFaultTolerance(2);                                 // Set fault tolerance, (count) → bool
    // 1, 2, 4 or 6 consecutive conversions; false for other counts.
    sensor.setPolarity(false);                             // Set OS/INT polarity, (activeHigh) → void
    // POL bit; false = active low (default).
    sensor.setThermostatMode(true);                                  // Set thermostat mode, (interrupt) → void
    // M bit; true = interrupt mode, cleared by any register read.

    sensor.shutdown();                                       // Shut down, () → void
    // SD bit; TEMP keeps its last value, I2C stays active.
    P("shutdown %d\r\n", sensor.isShutdown() ? 1 : 0);         // Read shutdown state, () → bool
    // CONF bit 0.
    sensor.wake();                                           // Wake, () → void
    // The next conversion result is ready after one conversion time.
    DELAY(200);

    auto onOs = [](float c) { char b[32]; P("OS at %s C\r\n", fmt3(b, sizeof(b), c)); };
    sensor.onInterrupt(onOs);                                // Subscribe to OS/INT edges, (callback, intPin=nullptr) → void
    // Needs an InputPin on the OS output (connection.intPin() or the intPin argument).
    P("OS active %d\r\n", sensor.pollInterrupt() ? 1 : 0);     // Poll the alert model, () → bool
    // Reads TEMP (resets an interrupt-mode OS), then TOS and THYS.
    sensor.offInterrupt();                                   // Unsubscribe, () → void

    sensor.writeConfig(0x00);                                // Write CONF, (value) → void
    // Back to the power-on default.
    sensor.setTos(80.0f);                                    // Set TOS, (celsius) → void
    sensor.setThys(75.0f);                                  // Set THYS, (celsius) → void
    while (true) HAL_Delay(1000);
}
