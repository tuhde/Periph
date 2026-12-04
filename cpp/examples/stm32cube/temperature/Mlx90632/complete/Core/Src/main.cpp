#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Mlx90632.h"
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

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Mlx90632Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

    const bool WRITE_EEPROM = false;    // set true to rewrite the refresh rate (limited EEPROM write cycles)
    const bool EXTENDED_RANGE = false;  // set true on a medical-version part to try the extended range

    Mlx90632Full sensor(connection);                         // Create MLX90632 Full driver, (connection with 2-byte register address)
    sensor.init();                                           // Read calibration, () → bool
                                                             // waits for eeprom_busy = 0, sets brown_out
    char a[32], b[32];
    float obj, amb;

    P("product code 0x%04X\r\n", sensor.productCode());        // Read product code, () → uint16_t
                                                             // EE_PRODUCT_CODE 0x2409: version and FOV
    uint16_t id[3];
    sensor.chipId(id);                                       // Read chip ID, (id[3]) → bool
                                                             // 0x2405–0x2407
    P("chip ID %04X %04X %04X\r\n", id[0], id[1], id[2]);

    sensor.read(obj, amb);                                   // Read temperatures, (objectC&, ambientC&) → bool
                                                             // waits for new_data, clears it afterwards
    P("object %s C  ambient %s C\r\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb));
    P("object %s C\r\n", fmt3(a, sizeof(a), sensor.readObject()));   // Read object temperature, () → °C
                                                             // still reads the full RAM set
    P("ambient %s C\r\n", fmt3(a, sizeof(a), sensor.readAmbient())); // Read ambient temperature, () → °C
                                                             // sensor package temperature
    int16_t raw[9];
    uint8_t n = sensor.readRaw(raw);                         // Read raw RAM words, (out[9]) → count
                                                             // RAM_4–RAM_9 (RAM_52–RAM_60 in extended range)
    for (uint8_t i = 0; i < n; i++) P("raw[%u] %d\r\n", (unsigned)i, (int)raw[i]);
    P("new data %d\r\n", (int)sensor.newData());               // Read new_data flag, () → bool
                                                             // REG_STATUS bit 0
    sensor.clearNewData();                                   // Clear new_data, () → bool
                                                             // read-modify-write of REG_STATUS
    P("cycle position %u\r\n", (unsigned)sensor.cyclePosition());  // Read cycle position, () → uint8_t
                                                             // REG_STATUS[6:2], 1 or 2

    sensor.setEmissivity(0.95f);                             // Set emissivity, (epsilon) → bool
                                                             // 0.1–1.0, driver-side only
    P("emissivity %s\r\n", fmt3(a, sizeof(a), sensor.getEmissivity()));  // Read emissivity, () → float
    P("object at 0.95 %s C\r\n", fmt3(a, sizeof(a), sensor.readObject()));  // Read object temperature, () → °C
    sensor.setEmissivity(1.0f);                              // Set emissivity, (epsilon) → bool

    sensor.setMode(Mlx90632Mode::STEP);                      // Set mode, (mode) → bool
                                                             // HALT, SLEEP_STEP, STEP, CONTINUOUS
    sensor.measureOnce(obj, amb);                            // Step measurement, (objectC&, ambientC&) → bool
                                                             // two soc triggers so both table halves are fresh
    P("step: object %s C  ambient %s C\r\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb));
    sensor.setMode(Mlx90632Mode::CONTINUOUS);                // Set mode, (mode) → bool

    P("refresh rate %s Hz\r\n", fmt3(a, sizeof(a), sensor.getRefreshRate()));  // Read refresh rate, () → Hz
                                                             // EE_MEAS_1 bits 10:8
    if (WRITE_EEPROM) {
        sensor.setRefreshRate(2.0f, true);                   // Write refresh rate, (hertz, allowEepromWrite) → bool
                                                             // 0.5–64 Hz, EEPROM erase + write in halt mode
    }
    if (EXTENDED_RANGE) {
        sensor.setMeasurementType(true);                     // Select measurement type, (extended) → bool
                                                             // reset, halt, meas_select 0x11, mode restored
        sensor.read(obj, amb);                               // Read temperatures, (objectC&, ambientC&) → bool
        P("extended object %s C\r\n", fmt3(a, sizeof(a), obj));
        sensor.setMeasurementType(false);                    // Select measurement type, (extended) → bool
    }

    uint16_t control = sensor.readRegister(0x3001);          // Read register, (address) → uint16_t
                                                             // raw 16-bit word, here REG_CONTROL
    P("REG_CONTROL 0x%04X\r\n", control);
    sensor.writeRegister(0x3001, control);                   // Write register, (address, value) → bool
                                                             // EEPROM region 0x2400–0x24FF refused

    sensor.softReset();                                      // Soft reset, () → bool
                                                             // 0x3005 ← 0x0006, then re-initialise
    P("after reset %s C\r\n", fmt3(a, sizeof(a), sensor.readObject()));  // Read object temperature, () → °C
    if (sensor.lastError() != Mlx90632Minimal::Error::OK)    // Last error, () → Error
        P("error %d\r\n", (int)sensor.lastError());
    while (true) HAL_Delay(1000);
}
