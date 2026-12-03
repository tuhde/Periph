#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "MLX90614.h"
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
    I2CConnectionSTM32Cube connection(&hi2c1, MLX90614Minimal::I2C_ADDRESS);

    OutputPinSTM32Cube wakePin(GPIOA, GPIO_PIN_8);           // PA8, wired to SDA through 1 kΩ
    wakePin.set(true);
    // Non-contact thermometer: ID and flags, 30 s of object/ambient readings
    // (aim at a hot cup, a hand and a wall), emissivity 1.0 → 0.95 and back
    // (effective after a power cycle), filter configuration, sleep and wake.
    MLX90614Full sensor(connection, MLX90614Minimal::I2C_ADDRESS, &wakePin); // Create MLX90614 Full driver, (connection, address=0x5A, wakePin=nullptr)
    sensor.init();                                           // No bus access, () → void

    char a[32], b[32];
    uint64_t id = sensor.readId();                           // Read device ID, () → uint64
    P("ID 0x%08lX%08lX\r\n", (unsigned long)(id >> 32), (unsigned long)(id & 0xFFFFFFFFUL));
    P("flags 0x%04X\r\n", sensor.readFlags());                 // Read flags, () → uint16
    P("address 0x%02X\r\n", sensor.getAddress());              // Read slave address, () → uint8
    float toMin = 0, toMax = 0;
    sensor.getRange(toMin, toMax);                           // Read PWM range, (&toMinC, &toMaxC) → bool
    P("range %s..%s C\r\n", fmt3(a, sizeof(a), toMin), fmt3(b, sizeof(b), toMax));

    for (int i = 0; i < 30; ++i) {
        float obj = sensor.readObjectTemperature();          // Read object temperature, () → °C
        float amb = sensor.readAmbientTemperature();         // Read ambient temperature, () → °C
        long raw = (long)sensor.readRawIr(1);                // Read raw IR, (channel 1–2) → int32
        P("obj %s C / amb %s C  raw IR1 %ld\r\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb), raw);
        DELAY(1000);
    }
    float t2 = sensor.readObject2Temperature();              // Read object 2 temperature, () → °C
    if (sensor.lastError() == MLX90614Minimal::Error::OK) P("object 2 %s C\r\n", fmt3(a, sizeof(a), t2));
    else P("single-zone part: no object 2\r\n");
    P("TA word 0x%04X\r\n", sensor.readRam(0x06));             // Read RAM word, (address 0x00–0x1F) → uint16

    float original = sensor.getEmissivity();                 // Read emissivity, () → float
    P("emissivity %s\r\n", fmt3(a, sizeof(a), original));
    sensor.setEmissivity(0.95f);                             // Write emissivity, (epsilon 0.1–1.0) → bool
    P("emissivity now %s (EEPROM 0x%04X)\r\n", fmt3(a, sizeof(a), sensor.getEmissivity()), sensor.readEeprom(0x04)); // Read EEPROM word, (address 0x00–0x1F) → uint16
    sensor.setEmissivity(original);                          // Write emissivity, (epsilon 0.1–1.0) → bool
    P("emissivity restored %s\r\n", fmt3(a, sizeof(a), sensor.getEmissivity()));

    uint16_t config = sensor.getConfig();                    // Read CONFIG1, () → uint16
    uint16_t firCode = (config >> 8) & 7;
    P("CONFIG1 0x%04X: IIR code %u, FIR code %u, gain code %u\r\n", config, config & 7, firCode, (config >> 11) & 7);
    sensor.setFilters(firCode >= 4 ? (uint16_t)(128 << (firCode - 4)) : 1024, config & 7); // Set filters, (fir 128–1024, iir 0–7) → bool
    sensor.setGain((config >> 11) & 7);                      // Set gain, (code 0–7) → bool

    sensor.sleep();                                          // Enter sleep, () → bool
    P("sleeping ...\r\n");
    DELAY(3000);
    sensor.wake();                                           // Wake, () → bool
    P("awake: obj %s C\r\n", fmt3(a, sizeof(a), sensor.readObjectTemperature())); // Read object temperature, () → °C
    while (true) HAL_Delay(1000);
}
