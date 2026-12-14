// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "PCF8574CharLcdConnection.h"
#include "HD44780.h"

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
    I2CConnectionSTM32Cube connection(&hi2c1, 0x27);
    // Two-row status display on a 16 x 2 module behind a PCF8574 backpack. Instead of the
    // backpack link:
    //   I2CCharLcdConnection link(connection);               AiP31068 0x3E / RW1063 0x3C..0x3F
    //   ParallelCharLcdConnection link(rs, e, d4, d5, d6, d7);  4-bit GPIO, R/W tied to GND
    PCF8574CharLcdConnection link(connection);               // Create backpack link, (connection, pins={rs 0, rw 1, e 2, backlight 3, d4..d7 4..7})
    HD44780Full lcd(link);                                    // Create HD44780 driver, (connection, columns=16, rows=2, rom=ROM_A00, tallFont=false)

    // --- Load the bar-graph characters ---
    // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress
    // bar can grow one pixel column at a time.
    for (uint8_t index = 0; index < 5; index++) {
        uint8_t rows[8];
        for (uint8_t i = 0; i < 8; i++) rows[i] = (0x1F << (4 - index)) & 0x1F;
        lcd.create_char(index, rows);                         // Define user character, (index 0..7, rows[8]) → bool
    }

    // --- Title ---
    // The degree, ohm and micro signs prove that the ROM variant matches the module.
    lcd.print_at(0, 0, "Status 25\xC2\xB0""C \xCE\xA9 \xC2\xB5");  // Write text, (col, row, text) → void

    // --- Progress bar, ten updates per second ---
    // 16 cells of 5 columns give 80 steps.
    for (int step = 0; step <= 80; step++) {
        lcd.set_cursor(0, 1);                                 // Move cursor, (col, row) → void
        for (int i = 0; i < step / 5; i++) lcd.write_char(4); // Write raw character code, (code) → void
        if (step % 5) lcd.write_char(step % 5 - 1);           // Write raw character code, (code) → void
        link.delay_ms(100);                                   // Wait, (ms) → void
    }

    // --- Scroll the title away and switch the backlight off ---
    for (int i = 0; i < 16; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
        link.delay_ms(200);                                   // Wait, (ms) → void
    }
    lcd.clear();                                              // Clear display, () → void
    lcd.backlight(false);                                     // Backlight, (on) → void

    printf("===DONE: 0 passed, 0 failed===\r\n");
    while (true) HAL_Delay(1000);
}
