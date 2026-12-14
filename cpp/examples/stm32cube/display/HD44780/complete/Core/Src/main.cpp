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
    // Other links:
    //   I2CCharLcdConnection link(connection);               AiP31068 0x3E / RW1063 0x3C..0x3F
    //   ParallelCharLcdConnection link(rs, e, d4, d5, d6, d7);  4-bit GPIO, R/W tied to GND
    PCF8574CharLcdConnection link(connection);               // Create backpack link, (connection, pins={rs 0, rw 1, e 2, backlight 3, d4..d7 4..7})
    HD44780Full lcd(link);                                    // Create HD44780 driver, (connection, columns=16, rows=2, rom=ROM_A00, tallFont=false)

    lcd.clear();                                              // Clear display, () → void
                                                              // spaces to all DDRAM, cursor to (0, 0) (5 ms)
    lcd.print_at(0, 0, "Complete example");                   // Write text, (col, row, text) → void
                                                              // UTF-8, mapped to the ROM variant, one cell per code point
    lcd.set_cursor(0, 1);                                     // Move cursor, (col, row) → void
                                                              // out-of-range positions are ignored
    lcd.write("21\xC2\xB0""C 4.7\xC2\xB5""F");                  // Write text at the cursor, (text) → void
                                                              // degree and micro signs exist in the A00 ROM
    lcd.write_char(0xF4);                                     // Write raw character code, (code) → void
                                                              // 0xF4 is the ohm sign in A00
    link.delay_ms(2000);                                      // Wait, (ms) → void

    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
                                                              // underline cursor plus blinking block
    link.delay_ms(2000);                                      // Wait, (ms) → void
    lcd.cursor(false);                                        // Cursor, (on, blink=false) → void

    const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    lcd.create_char(0, heart);                                // Define user character, (index 0..7, rows[8]) → bool
                                                              // 8 rows of 5 bits into CGRAM, DDRAM address restored
    lcd.clear();                                              // Clear display, () → void
    lcd.write("I ");                                          // Write text at the cursor, (text) → void
    lcd.write_char(0);                                        // Write raw character code, (code) → void
                                                              // codes 0..7 show the CGRAM characters
    link.delay_ms(2000);                                      // Wait, (ms) → void

    lcd.home();                                               // Return home, () → void
                                                              // address 0 and display shift undone, DDRAM kept
    lcd.shift_cursor(true);                                   // Move cursor, (right) → void
                                                              // one cell without writing
    lcd.set_ddram_address(16);                                // Raw DDRAM address, (address 0x00..0x7F) → void
                                                              // first cell right of the visible window
    lcd.write("hidden text");                                 // Write text at the cursor, (text) → void
    for (int i = 0; i < 16; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
                                                              // scrolls every row, DDRAM unchanged
        link.delay_ms(200);                                   // Wait, (ms) → void
    }
    lcd.home();                                               // Return home, () → void

    lcd.set_entry_mode(false, false);                         // Entry mode, (increment, shift) → void
                                                              // the cursor now moves left after each character
    lcd.print_at(15, 1, "desrever");                          // Write text, (col, row, text) → void
    lcd.set_entry_mode(true, false);                          // Entry mode, (increment, shift) → void
    link.delay_ms(2000);                                      // Wait, (ms) → void

    lcd.send_command(0x0C);                                   // Raw instruction, (value) → void
                                                              // display on, cursor off; bypasses address tracking
    lcd.set_cursor(0, 0);                                     // Move cursor, (col, row) → void
    lcd.send_data(0x2A);                                      // Raw data byte, (value) → void
                                                              // writes '*' at the cursor
    link.delay_ms(1000);                                      // Wait, (ms) → void

    lcd.display(false);                                       // Display on/off, (on) → void
                                                              // DDRAM content is kept
    link.delay_ms(800);                                       // Wait, (ms) → void
    lcd.display(true);                                        // Display on/off, (on) → void
    lcd.backlight(false);                                     // Backlight, (on) → void
    link.delay_ms(800);                                       // Wait, (ms) → void
    lcd.backlight(true);                                      // Backlight, (on) → void

    printf("===DONE: 0 passed, 0 failed===\r\n");
    while (true) HAL_Delay(1000);
}
