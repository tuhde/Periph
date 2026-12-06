#include <stdio.h>
#include <string.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "47XXX.h"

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

static uint32_t now_ms(void) { return HAL_GetTick(); }

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x50, nullptr, nullptr, 2);   // Create SRAM connection, (hi2c, addr, int=null, en=null, reg_bytes=2)
    I2CConnectionSTM32Cube control(&hi2c1, 0x18, nullptr, nullptr, 1);      // Create control connection, (hi2c, addr=0x18, int=null, en=null, reg_bytes=1)
    EERAM47XXXFull ram(connection, 2048, control);                        // Create 47XXX driver, (connection, size, control_connection) → void
    // --- Power-fail-safe boot counter ---
    // A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a VCAP
    // capacitor fitted it survives every power cut.
    uint8_t raw[4];
    ram.read(0x0000, raw, 4);                                               // Sequential read, (address, buf, length) → bool
    uint32_t counter = (((uint32_t)raw[0] << 24) | ((uint32_t)raw[1] << 16) | ((uint32_t)raw[2] << 8) | raw[3]) + 1;
    raw[0] = counter >> 24; raw[1] = counter >> 16; raw[2] = counter >> 8; raw[3] = counter;
    ram.write(0x0000, raw, 4);                                              // Sequential write, (address, data, length) → bool
    printf("Boot count: %u\n", (unsigned)counter);

    // --- STATUS ---
    ram.set_auto_store(true);                                               // Enable/disable Auto-Store, (enable) → void
    printf("AM=%d ASE=%d BP=%u EVENT=%d\n",
          (int)ram.array_modified(),                                        // Array modified, () → bool
          (int)ram.auto_store_enabled(),                                    // Auto-Store enabled, () → bool
          (unsigned)ram.block_protect(),                                    // Get block-protect bits, () → uint8_t
          (int)ram.event());                                                // Hardware Store seen on HS, () → bool

    // --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
    // SRAM has no write cycle, so the records go in at full bus speed.
    const uint16_t LOG_BASE = 0x0010, RECORD = 16, COUNT = 100;
    uint8_t rec[RECORD] = {0};
    uint32_t t0 = now_ms();
    for (uint16_t i = 0; i < COUNT; i++) {
        rec[0] = i >> 8; rec[1] = (uint8_t)i;
        rec[4] = raw[0]; rec[5] = raw[1]; rec[6] = raw[2]; rec[7] = raw[3];
        ram.write(LOG_BASE + i * RECORD, rec, RECORD);                      // Sequential write, (address, data, length) → bool
    }
    uint32_t dt = now_ms() - t0;
    if (dt == 0) dt = 1;
    printf("Logged %u bytes in %u ms = %u B/s\n", (unsigned)(COUNT * RECORD), (unsigned)dt,
          (unsigned)((uint32_t)COUNT * RECORD * 1000u / dt));

    // --- Store, scramble, Recall ---
    ram.write(0x0000, raw, 4);                                              // Sequential write, (address, data, length) → bool
    ram.store();                                                            // Software Store SRAM → EEPROM, () → void
    uint8_t scrambled[4] = {0xFF, 0xFF, 0xFF, 0xFF};
    ram.write(0x0000, scrambled, 4);
    ram.recall();                                                           // Software Recall EEPROM → SRAM, () → void
    uint8_t again[4];
    ram.read(0x0000, again, 4);
    printf("Counter survived recall: %s\n", memcmp(again, raw, 4) == 0 ? "yes" : "no");

    // --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
    // A write to a protected address is NACKed by the chip and not stored.
    const uint16_t last = ram.size() - 1;                                   // Get array size, () → uint16_t
    ram.write_byte(last, 0x55);                                             // Write a single byte, (address, value) → bool
    ram.set_block_protect(1);                                               // Set block-protect bits, (bp 0–7) → bool
    ram.write_byte(last, 0xAA);
    printf("Protected byte unchanged: %s\n", ram.read_byte(last) == 0x55 ? "yes" : "no");  // Read a single byte, (address) → uint8_t
    ram.set_block_protect(0);
    ram.clear_event();                                                      // Clear the EVENT flag, () → void
    ram.fill(LOG_BASE, COUNT * RECORD, 0);                                  // Fill a range, (address, length, value=0) → bool
    while (true) {
        HAL_Delay(1000);
    }
}
