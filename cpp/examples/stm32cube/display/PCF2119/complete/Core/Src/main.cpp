#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "PCF2119.h"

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
    // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is 0).
    PCF2119Full lcd(connection, 2119, 'A', 5.0f);              // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=0 V)

    lcd.configure(PCF2119Full::LAYOUT_2_LINES);                // Function set, (layout) → bool
                                                               // layouts: LAYOUT_2_LINES, LAYOUT_1_LINE, LAYOUT_1_LINE_MUX9
    int rows = lcd.rows(), columns = lcd.columns();            // Current layout, () → uint8_t
    (void)rows; (void)columns;
    lcd.set_vlcd(5.0f);                                        // Character-mode LCD voltage, (volts) → bool — 0 = generator off, 2.2 .. 6.5 V
    lcd.set_icon_vlcd(5.0f);                                   // Icon-mode LCD voltage, (volts) → bool
    lcd.set_voltage_multiplier(4);                             // HV generator stages, (stages 2..4) → bool
    lcd.set_temperature_coefficient(0);                        // Temperature coefficient, (level 0..3) → bool
    lcd.clear();                                               // Clear display, () → void
                                                               // fills DDRAM with spaces, cursor to home (2 ms)
    lcd.print_at(0, 0, "Complete example");                    // Write text, (col, row, text) → void
    lcd.set_cursor(0, 1);                                      // Move cursor, (col, row) → void
    lcd.write("Cursor + blink");                               // Write text at the cursor, (text) → void
    lcd.cursor(true, true);                                    // Cursor, (on, blink=false) → void
    HAL_Delay(2000);
    lcd.cursor(false, false);                                  // Cursor, (on, blink=false) → void

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t arrow[8] = {0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00};
    lcd.create_char(8, heart);                                 // Define user character, (index 0..15, rows[8]) → bool
                                                               // 8 rows of 5 bits into CGRAM, address counter back where it was
    lcd.create_char(9, arrow);                                 // Define user character, (index 0..15, rows[8]) → bool
    lcd.clear();                                               // Clear display, () → void
    lcd.set_cursor(0, 0);                                      // Move cursor, (col, row) → void
    lcd.write("I ");                                           // Write text at the cursor, (text) → void
    lcd.write_char(8);                                         // Write raw character code, (code) → void
    static const uint8_t codes[] = {0x20, 0x41, 0x42, 0x43, 0x20, 9};
    lcd.write_chars(codes, sizeof(codes));                     // Write raw character codes, (codes, len) → void
    HAL_Delay(2000);

    lcd.clear();                                               // Clear display, () → void
    lcd.set_entry_mode(true, false);                           // Entry mode, (increment, shift=false) → void
    lcd.print_at(0, 0, "Shift display ->");                    // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "0123456789ABCDEF");                    // Write text, (col, row, text) → void
    HAL_Delay(1000);
    for (int i = 0; i < 6; i++) {
        lcd.shift_display(true);                               // Shift display, (right) → void
        HAL_Delay(300);
    }
    lcd.home();                                                // Return home, () → void — undoes the display shift
    lcd.shift_cursor(true);                                    // Shift cursor, (right) → void
    HAL_Delay(1000);

    lcd.set_icon(0, true);                                     // Icon on/off, (index 0..159, on, blink=false) → bool
    lcd.set_icon(1, true, true);                               // Icon on/off, (index 0..159, on, blink=false) → bool
    lcd.set_icon_mode(false, true, false);                     // Icon control, (icons_only, blink=false, direct=false) → void
                                                               // direct = true must NOT be used with an external VLCD supply
    HAL_Delay(1500);
    lcd.clear_icons();                                         // All icons off, () → void
    lcd.set_orientation(true, true);                           // Mirror columns / rows, (mirror_columns, mirror_rows) → void
    HAL_Delay(1000);
    lcd.set_orientation(false, false);                         // Mirror columns / rows, (mirror_columns, mirror_rows) → void
    lcd.set_screen(false);                                     // Split-screen column connection, (mirrored) → void

    lcd.display(false);                                        // Display on/off, (on) → void
    HAL_Delay(800);
    lcd.display(true);                                         // Display on/off, (on) → void
    lcd.reset_by_instruction();                                // Re-run the initialisation sequence, () → void
    bool busy = false; uint8_t address = 0;
    lcd.read_busy(busy, address);                              // Busy flag and address counter, (busy&, address&) → bool — needs a connection that can read

    printf("===DONE: 0 passed, 0 failed===\r\n");
    while (true) HAL_Delay(1000);
}
