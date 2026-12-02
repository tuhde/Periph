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
    lcd.configure(PCF2116Full::LAYOUT_2X24);                  // Function set, (layout, generator=false) → bool

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM; they are written to the display as codes 0 and 1.
    static const uint8_t degree[8] = {0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00};
    static const uint8_t heart[8]  = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    lcd.create_char(0, degree);                               // Define user character, (index 0..15, rows[8]) → bool
    lcd.create_char(1, heart);                                // Define user character, (index 0..15, rows[8]) → bool

    // --- Static title line ---
    lcd.clear();                                              // Clear display, () → void
    lcd.print_at(0, 0, "Periph PCF2116 status");              // Write text, (col, row, text) → void

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for (int seconds = 0; seconds < 10; seconds++) {
        char line[16];
        snprintf(line, sizeof(line), "Up %3d s  21.5", seconds);
        lcd.set_cursor(0, 1);                                 // Move cursor, (col, row) → void
        lcd.write(line);                                      // Write text at the cursor, (text) → void
        lcd.write_char(0);                                    // Write raw character code, (code) → void
        lcd.write("C ");                                      // Write text at the cursor, (text) → void
        lcd.write_char(1);                                    // Write raw character code, (code) → void
        HAL_Delay(1000);
    }

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
        HAL_Delay(200);
    }
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(true);                              // Shift display, (right) → void
        HAL_Delay(200);
    }
    lcd.home();                                               // Return home, () → void

    // --- Cursor and blink ---
    lcd.set_cursor(21, 0);                                    // Move cursor, (col, row) → void
    lcd.cursor(true, false);                                  // Cursor, (on, blink=false) → void
    HAL_Delay(1500);
    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
    HAL_Delay(1500);
    lcd.cursor(false, false);                                 // Cursor, (on, blink=false) → void

    lcd.clear();                                              // Clear display, () → void
    lcd.display(false);                                       // Display on/off, (on) → void

    printf("===DONE: 0 passed, 0 failed===\r\n");
    while (true) HAL_Delay(1000);
}
