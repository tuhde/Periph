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

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x50, nullptr, nullptr, 2);   // Create SRAM connection, (hi2c, addr, int=null, en=null, reg_bytes=2)
    I2CConnectionSTM32Cube control(&hi2c1, 0x18, nullptr, nullptr, 1);      // Create control connection, (hi2c, addr=0x18, int=null, en=null, reg_bytes=1)
    EERAM47XXXFull ram(connection, 512, control);                         // Create 47XXX driver, (connection, size, control_connection) → void
    printf("Size: %u bytes\n", (unsigned)ram.size());                         // Get array size, () → uint16_t
    ram.set_max_chunk(16);                                                  // Set max bytes per bus transaction, (max_chunk 1–32=30) → void
    printf("max_chunk: %u\n", (unsigned)ram.max_chunk());                     // Get max bytes per bus transaction, () → uint8_t

    ram.write_byte(0x0010, 0xA5);                                           // Write a single byte, (address 0–size-1, value 0–255) → bool
                                                                            // no write cycle, no polling
    uint8_t b = ram.read_byte(0x0010);                                      // Read a single byte, (address 0–size-1) → uint8_t
    printf("Byte: 0x%02X\n", (unsigned)b);

    uint8_t block[40];
    for (uint8_t i = 0; i < 40; i++) block[i] = i;
    ram.write(0x0100, block, 40);                                           // Sequential write, (address, data, length) → bool
                                                                            // split into max_chunk-byte transactions
    uint8_t back[40];
    ram.read(0x0100, back, 40);                                             // Sequential read, (address, buf, length) → bool
    printf("Block[39]: %u\n", (unsigned)back[39]);
    ram.fill(0x0100, 40, 0xFF);                                             // Fill a range, (address, length, value=0) → bool
    ram.read(0x0100, back, 8);
    printf("After fill: 0x%02X\n", (unsigned)back[0]);

    printf("STATUS: 0x%02X\n", (unsigned)ram.read_status());                  // Read the STATUS register, () → uint8_t
    printf("AM: %d\n", (int)ram.array_modified());                           // Array modified since last Store/Recall, () → bool
    printf("ASE: %d\n", (int)ram.auto_store_enabled());                      // Auto-Store enabled, () → bool
    ram.set_auto_store(true);                                               // Enable/disable Auto-Store, (enable) → void
                                                                            // non-volatile; waits TWC (1 ms)
    printf("EVENT: %d\n", (int)ram.event());                                 // Hardware Store seen on HS, () → bool
    ram.clear_event();                                                      // Clear the EVENT flag, () → void
    printf("BP: %u\n", (unsigned)ram.block_protect());                       // Get block-protect bits, () → uint8_t
    ram.set_block_protect(0);                                               // Set block-protect bits, (bp 0–7) → bool
                                                                            // 1 = upper 1/64 … 7 = whole array

    ram.store();                                                            // Software Store SRAM → EEPROM, () → void
                                                                            // waits TSTORE (8 ms / 25 ms)
    ram.recall();                                                           // Software Recall EEPROM → SRAM, () → void
                                                                            // waits TRECALL (2 ms / 5 ms)
    ram.read(0x0100, back, 8);
    printf("Recalled: 0x%02X\n", (unsigned)back[0]);
    while (true) {
        HAL_Delay(1000);
    }
}
