#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "PCF2116.h"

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
    I2CConnectionSTM32Cube connection(&hi2c1, 0x3A);
    PCF2116Full lcd(connection);                              // Create PCF2116 driver, (connection, layout=LAYOUT_2X24, generator=false)

    lcd.configure(PCF2116Full::LAYOUT_2X24, false);           // Function set, (layout, generator=false) → bool
                                                          // layouts: LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24, LAYOUT_4X12
    int lines = lcd.lines(), columns = lcd.columns();         // Current layout, () → uint8_t
    (void)lines; (void)columns;
    lcd.clear();                                              // Clear display, () → void
                                                          // fills DDRAM with spaces, cursor to home (2 ms)
    lcd.print_at(0, 0, "Complete example");                   // Write text, (col, row, text) → void
    lcd.set_cursor(0, 1);                                     // Move cursor, (col, row) → void
    lcd.write("Cursor + blink");                              // Write text at the cursor, (text) → void
    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
    HAL_Delay(2000);
    lcd.cursor(false, false);                                 // Cursor, (on, blink=false) → void

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t arrow[8] = {0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00};
    lcd.create_char(0, heart);                                // Define user character, (index 0..15, rows[8]) → bool
                                                          // 8 rows of 5 bits into CGRAM, address counter back to DDRAM 0
    lcd.create_char(9, arrow);                                // Define user character, (index 0..15, rows[8]) → bool
    lcd.clear();                                              // Clear display, () → void
    lcd.set_cursor(0, 0);                                     // Move cursor, (col, row) → void
    lcd.write("I ");                                          // Write text at the cursor, (text) → void
    lcd.write_char(0);                                        // Write raw character code, (code) → void
    static const uint8_t codes[] = {0x20, 0x41, 0x42, 0x43, 0x20, 9};
    lcd.write_chars(codes, sizeof(codes));                    // Write raw character codes, (codes, len) → void
    HAL_Delay(2000);

    lcd.clear();                                              // Clear display, () → void
    lcd.set_entry_mode(true, false);                          // Entry mode, (increment, shift=false) → void
    lcd.print_at(0, 0, "Shift display ->");                   // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "0123456789ABCDEFGHIJKLMN");           // Write text, (col, row, text) → void
    HAL_Delay(1000);
    for (int i = 0; i < 6; i++) {
        lcd.shift_display(true);                              // Shift display, (right) → void
        HAL_Delay(300);
    }
    lcd.home();                                               // Return home, () → void — undoes the display shift
    lcd.shift_cursor(true);                                   // Shift cursor, (right) → void
    HAL_Delay(1000);

    lcd.display(false);                                       // Display on/off, (on) → void
    HAL_Delay(800);
    lcd.display(true);                                        // Display on/off, (on) → void
    lcd.reset_by_instruction();                               // Initialisation by instruction, () → void — datasheet Table 9
    bool busy = false; uint8_t address = 0;
    lcd.read_busy(busy, address);                             // Busy flag and address counter, (busy&, address&) → bool — needs a connection that can read

    printf("===DONE: 0 passed, 0 failed===\r\n");
    while (true) HAL_Delay(1000);
}
