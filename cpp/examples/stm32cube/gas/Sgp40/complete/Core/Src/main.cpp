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
    // The sensor has the fixed address 0x59 (no ID register; the serial number is the presence check).
    sensor.init();                                           // Read serial number, () → bool
    // No measurement is started; the hotplate starts with the first read.

    uint64_t serial = 0;
    sensor.serial_number(serial);                            // Serial number, (serial&) → bool
    // Command 0x3682, three CRC-checked words.
    printf("serial %04x%08lx\r\n", (unsigned)(serial >> 32), (unsigned long)(serial & 0xFFFFFFFFUL));
    bool passed = false;
    sensor.self_test(passed);                                // Self-test, (passed&) → bool
    // Command 0x280E, 320 ms; true if the result byte is 0xD4.
    printf("self-test %s\r\n", passed ? "passed" : "failed");

    SGP40Measurement m;
    sensor.read(m);                                          // Measure VOC signal, (measurement&) → bool
    // Command 0x260F with the stored compensation (default 50 %RH / 25 °C), waits 30 ms; call once per second.
    printf("raw %u  VOC index %ld\r\n", (unsigned)m.voc_raw, (long)m.voc_index);
    uint16_t raw = 0;
    sensor.read_raw(raw);                                    // Raw signal, (raw&) → bool
    // One SRAW_VOC measurement; the Gas Index Algorithm is not advanced.
    sensor.read_raw(raw, 45.0f, 22.5f);                      // Raw signal with live compensation, (raw&, humidityRh, temperatureC) → bool
    // Humidity and temperature are converted to ticks with CRC.
    printf("raw %u\r\n", (unsigned)raw);
    int32_t index = 0;
    sensor.read_voc_index(index);                            // VOC Index, (index&) → bool
    // One raw measurement followed by the Gas Index Algorithm; 0 during the initial blackout.
    sensor.read_voc_index(index, 45.0f, 22.5f);              // VOC Index with live compensation, (index&, humidityRh, temperatureC) → bool
    printf("VOC index %ld\r\n", (long)index);
    sensor.set_compensation(45.0f, 22.5f);                   // Store compensation, (humidityRh, temperatureC) → void
    // Used by later read / read_raw / read_voc_index calls.
    sensor.clear_compensation();                             // Default compensation, () → void
    sensor.reset_algorithm();                                // Reset the algorithm, () → void
    // Drops the learned baseline; the 45 s blackout restarts.
    sensor.heater_off();                                     // Heater off, () → bool
    // Command 0x3615; the next measurement restarts the hotplate (allow warm-up).
    printf("serial word 0 via read_word: 0x%04lx\r\n", (long)sensor.read_word(0x3682));   // Raw read, (command) → int32_t
    // Writes the command, waits 30 ms, reads one CRC-checked word.
    const uint8_t compensation[4] = {0x80, 0x00, 0x66, 0x66};
    sensor.write_command(0x260F, compensation, 4);           // Raw write, (command, data, len) → bool
    // The driver appends a CRC to every parameter word.
    // sensor.soft_reset(generalCall);                       // General-call soft reset, (generalCall) → bool
    // generalCall is a Connection bound to address 0x00; resets every general-call device on the bus.
    while (true) HAL_Delay(1000);
}
