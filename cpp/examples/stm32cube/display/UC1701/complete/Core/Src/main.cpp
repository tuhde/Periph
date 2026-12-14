// UC1701 complete example: 102 x 64 monochrome LCD module (EA DOGS102), NUCLEO-F411RE
// Wiring: SDA=PA7 (D11), SCK=PA5 (D13), CS0=PB6 (D10), CD=PC7 (D9), RST=PA9 (D8).
// Complete: every Full method - drawing, icons, contrast, modes, flip, scroll, power.
#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "DisplayConnectionSTM32Cube.h"
#include "OutputPinSTM32Cube.h"
#include "InputPinSTM32Cube.h"
#include "UC1701.h"

#define DELAY_MS(ms) HAL_Delay(ms)
#define PRINT printf
#define NOW_MS() HAL_GetTick()

static UART_HandleTypeDef huart2;
static SPI_HandleTypeDef hspi1;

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

// SPI1 write-only on the Arduino header: PA5=SCK (D13), PA7=MOSI (D11). Mode 0,
// MSB first. SPI1 is on APB2 (100 MHz): /32 gives 3.125 MHz, safe for the UC1701
// at every supply voltage.
static void spi1_init(void) {
    __HAL_RCC_SPI1_CLK_ENABLE();

    GPIO_InitTypeDef gpioInit = {};
    gpioInit.Pin       = GPIO_PIN_5 | GPIO_PIN_7;
    gpioInit.Mode      = GPIO_MODE_AF_PP;
    gpioInit.Pull      = GPIO_NOPULL;
    gpioInit.Speed     = GPIO_SPEED_FREQ_VERY_HIGH;
    gpioInit.Alternate = GPIO_AF5_SPI1;
    HAL_GPIO_Init(GPIOA, &gpioInit);

    hspi1.Instance               = SPI1;
    hspi1.Init.Mode              = SPI_MODE_MASTER;
    hspi1.Init.Direction         = SPI_DIRECTION_2LINES;
    hspi1.Init.DataSize          = SPI_DATASIZE_8BIT;
    hspi1.Init.CLKPolarity       = SPI_POLARITY_LOW;
    hspi1.Init.CLKPhase          = SPI_PHASE_1EDGE;
    hspi1.Init.NSS               = SPI_NSS_SOFT;
    hspi1.Init.BaudRatePrescaler = SPI_BAUDRATEPRESCALER_32;
    hspi1.Init.FirstBit          = SPI_FIRSTBIT_MSB;
    hspi1.Init.TIMode            = SPI_TIMODE_DISABLE;
    hspi1.Init.CRCCalculation    = SPI_CRCCALCULATION_DISABLE;
    HAL_SPI_Init(&hspi1);
}

static void run(UC1701Full<DisplayConnectionSTM32Cube>& lcd) {
    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                            // Clear framebuffer, () → void
                                                            // the panel is unchanged until show()
    lcd.fill(true);                                         // Fill framebuffer, (on=true) → void
                                                            // sets (or clears) every pixel
    lcd.fill(false);                                        // Fill framebuffer, (on=true) → void
    lcd.draw_rect(0, 0, 102, 64);                           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.draw_line(0, 0, 101, 63);                           // Draw line, (x0, y0, x1, y1, on=true) → void
                                                            // Bresenham line into the framebuffer
    lcd.draw_rect(10, 10, 30, 20, true, true);              // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
                                                            // filled rectangle
    lcd.set_pixel(51, 32, true);                            // Set pixel, (x, y, on=true) → void
    bool lit = lcd.get_pixel(51, 32);                       // Read framebuffer pixel, (x, y) → bool
                                                            // reads the framebuffer, not the panel
    static const uint8_t icon[8] = {0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42};
    lcd.blit(80, 16, icon, sizeof(icon));                   // Copy bitmap, (x, y multiple of 8, columns, len, height_pages=1) → bool
    lcd.show();                                             // Send framebuffer to the display, () → void
    DELAY_MS(2000);
    lcd.show_page(2);                                       // Send one framebuffer page, (page 0..7) → void
                                                            // cheaper partial update of 8 rows
    static const uint8_t icons[102] = {0};
    lcd.write_icons(icons, sizeof(icons));                  // Write the icon line, (columns, len=width) → bool
                                                            // RAM page 8; modules without an icon line show nothing

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    lcd.set_contrast(24);                                   // Set electronic volume, (value 0..63) → bool
                                                            // at ratios 5..7 limited to 62, 48 and 37 (VLCD below 11.5 V)
    lcd.set_resistor_ratio(6);                              // Set regulator resistor ratio, (ratio code 0..7) → bool
    lcd.set_bias(7);                                        // Set LCD bias, (7 or 9) → bool
                                                            // 1/7 bias, used by some modules
    DELAY_MS(1000);
    lcd.set_bias(9);                                        // Set LCD bias, (7 or 9) → bool
    lcd.set_resistor_ratio(7);                              // Set regulator resistor ratio, (ratio code 0..7) → bool
    lcd.set_contrast(16);                                   // Set electronic volume, (value 0..63) → bool
    lcd.set_temp_compensation(-0.05f);                      // Set temperature compensation, (-0.05 or -0.11 %/°C) → bool
                                                            // UC1701 only
    lcd.set_temp_compensation(-0.11f);                      // Set temperature compensation, (-0.05 or -0.11 %/°C) → bool
    lcd.set_power(true, true, true);                        // Power control, (booster, regulator, follower) → void

    // Display modes and orientation.
    lcd.set_invert(true);                                   // Invert display, (on) → void
                                                            // RAM is unchanged
    DELAY_MS(1000);
    lcd.set_invert(false);                                  // Invert display, (on) → void
    lcd.set_all_on(true);                                   // Force all pixels on, (on) → void
                                                            // RAM is kept
    DELAY_MS(1000);
    lcd.set_all_on(false);                                  // Force all pixels on, (on) → void
    lcd.set_flip(true, true);                               // Mirror display, (horizontal, vertical) → void
                                                            // relative to the constructor orientation; rewrites the picture
    DELAY_MS(1500);
    lcd.set_flip(false, false);                             // Mirror display, (horizontal, vertical) → void
    for (uint8_t line = 0; line < 64; line += 2) {
        lcd.set_start_line(line);                           // Scroll the image up, (line 0..63) → void
        DELAY_MS(50);
    }
    lcd.set_start_line(0);                                  // Scroll the image up, (line 0..63) → void

    // Power, maintenance and raw commands.
    lcd.set_display(false);                                 // Display on/off, (on) → void
                                                            // RAM and settings are kept
    DELAY_MS(1000);
    lcd.set_display(true);                                  // Display on/off, (on) → void
    lcd.sleep();                                            // Enter power save, () → void
                                                            // display off, all pixels on
    DELAY_MS(1000);
    lcd.wake();                                             // Leave power save, () → void
    lcd.refresh();                                          // Refresh the controller, () → void
                                                            // software reset, every cached setting again, then the picture
    const uint8_t nop = 0xE3;
    lcd.send_command(&nop, 1);                              // Send raw command stream, (bytes, len) → void
    // lcd.set_n_line(13);       // N-line inversion, (lines 0..32) → bool — NT7534Full only, in place of set_temp_compensation
    // uint8_t reset = 0xE2; lcd.send_command(&reset, 1);  // before cutting power: discharges the LCD capacitors
    PRINT("pixel read back: %d\n", lit ? 1 : 0);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    spi1_init();

    OutputPinSTM32Cube cs(GPIOB, GPIO_PIN_6);       // CS# pin, (port, pin)
    OutputPinSTM32Cube dc(GPIOC, GPIO_PIN_7);       // D/C# pin, (port, pin)
    OutputPinSTM32Cube res(GPIOA, GPIO_PIN_9);      // RES# pin, (port, pin)

    DisplayConnectionSTM32Cube connection(&hspi1, &cs, &dc, &res, nullptr);  // Create display connection, (hspi, cs, dc, res, busy=none)
    static UC1701Full<DisplayConnectionSTM32Cube> lcd(connection);  // Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9, resistor_ratio=7, contrast=16, ...)

    if (!lcd.valid()) {
        printf("UC1701 init failed (check wiring)\r\n");
        while (true) HAL_Delay(1000);
    }

    run(lcd);

    while (true) {
        HAL_Delay(1000);
    }
}
