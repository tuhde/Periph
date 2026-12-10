// SSD1351 complete example: Waveshare 1.5inch RGB OLED on a NUCLEO-F411RE.
//
// Complete: every Full method — software drawing, partial update, contrast and master contrast, display modes, flip and colour order, start line, timing and pre-charge settings, gray table, scrolling and sleep.
// copy/dim/clear, scrolling, contrast, master current, flip, display modes, power save.
//
// Wiring (same pins as the Waveshare e-Paper Shield, no BUSY line, 3.3 V logic):
//   DIN  = PA7 (D11, SPI1 MOSI)     CLK  = PA5 (D13, SPI1 SCK)
//   CS   = PB6 (D10)                DC   = PC7 (D9)
//   RST  = PA9 (D8)                 VCC  = 3V3      GND = GND
// Progress goes to USART2 (ST-LINK virtual COM port, 115200 8N1).
#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "DisplayConnectionSTM32Cube.h"
#include "OutputPinSTM32Cube.h"
#include "InputPinSTM32Cube.h"
#include "SSD1351.h"

static UART_HandleTypeDef huart2;
static SPI_HandleTypeDef hspi1;

#define DELAY_MS(ms) HAL_Delay(ms)
#define PRINT(...) printf(__VA_ARGS__)
#define NOW_MS() HAL_GetTick()

// 128 x 128 pixels, RGB565 (2 bytes each, high byte first).
static uint8_t frameBuffer[128 * 128 * 2];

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
// MSB first. SPI1 is on APB2 (100 MHz): /32 gives 3.1 MHz; the SSD1351 allows
// up to 6.6 MHz writes (150 ns cycle), the vendor demo ran at about 3 MHz.
static void spi1_init(void) {
    __HAL_RCC_SPI1_CLK_ENABLE();

    GPIO_InitTypeDef gpioInit = {};
    gpioInit.Pin       = GPIO_PIN_5 | GPIO_PIN_7;
    gpioInit.Mode      = GPIO_MODE_AF_PP;
    gpioInit.Pull      = GPIO_NOPULL;
    gpioInit.Speed     = GPIO_SPEED_FREQ_HIGH;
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
    SSD1351Full<DisplayConnectionSTM32Cube> oled(connection, frameBuffer, sizeof(frameBuffer));  // Create SSD1351 driver, (connection, buffer, buffer_size, width=128, height=128, remap=0x44)
    typedef SSD1351Full<DisplayConnectionSTM32Cube> Chip;

    if (!oled.valid()) {
        printf("SSD1351 init failed (check wiring)\r\n");
        while (true) HAL_Delay(1000);
    }

    oled.clear(Chip::BLACK);                        // Fill framebuffer, (color=BLACK)
                                                    // sets every pixel; the display is unchanged until show()
    oled.fill(Chip::BLUE);                          // Fill framebuffer, (color)
    oled.draw_rect(0, 0, 128, 128, Chip::WHITE);    // Software rectangle, (x, y, w, h, color, fill=false)
                                                    // outline into the framebuffer
    oled.draw_rect(8, 8, 40, 30, Chip::RED, true);  // Software rectangle, (x, y, w, h, color, fill=false)
    oled.draw_line(0, 0, 127, 127, Chip::GREEN);    // Software line, (x0, y0, x1, y1, color)
                                                    // Bresenham diagonal; the chip has no drawing engine
    oled.draw_line(0, 127, 127, 0, Chip::CYAN);     // Software line, (x0, y0, x1, y1, color)
    uint8_t sprite[8 * 8 * 2];
    for (int i = 0; i < 64; i++) {
        uint16_t px = (((i / 8) + (i % 8)) & 1) ? Chip::YELLOW : Chip::MAGENTA;
        sprite[2 * i] = static_cast<uint8_t>(px >> 8);
        sprite[2 * i + 1] = static_cast<uint8_t>(px);
    }
    oled.blit(90, 10, sprite, 8, 8);                // Copy RGB565 bitmap, (x, y, data, w, h)
                                                    // two bytes per pixel, high byte first
    oled.set_pixel(64, 64, Chip::WHITE);            // Set pixel, (x, y, color=WHITE)
    uint16_t c = oled.get_pixel(64, 64);            // Read framebuffer pixel, (x, y) → int RGB565
    PRINT("pixel 0x%04X\n", c);
    oled.show();                                    // Send framebuffer, () → None
                                                    // windows 0..127 x 0..127 then one 0x5C write of 32768 bytes
    DELAY_MS(2000);

    oled.fill(Chip::BLACK);                         // Fill framebuffer, (color)
    oled.draw_rect(40, 40, 48, 48, Chip::WHITE, true);  // Software rectangle, (x, y, w, h, color, fill=false)
    oled.show_region(32, 32, 64, 64);               // Send region, (x, y, w, h)
                                                    // only the rows of the window are transferred
    DELAY_MS(2000);

    oled.set_display_mode(Chip::MODE_INVERSE);      // Display mode, (mode)
    DELAY_MS(1500);
    oled.set_display_mode(Chip::MODE_ON);           // Display mode, (mode)
    DELAY_MS(1000);
    oled.set_display_mode(Chip::MODE_OFF);          // Display mode, (mode)
    DELAY_MS(1000);
    oled.set_display_mode(Chip::MODE_NORMAL);       // Display mode, (mode)

    oled.set_contrast(0x30, 0x30, 0x30);            // Channel contrast, (a, b, c) 0..255
    DELAY_MS(1000);
    oled.set_contrast(0x8A, 0x51, 0x8A);            // Channel contrast, (a, b, c) 0..255
    oled.set_master_contrast(4);                    // Master contrast, (n 1..16) n/16
    DELAY_MS(1000);
    oled.set_master_contrast(16);                   // Master contrast, (n 1..16) n/16

    oled.set_flip(true, false);                     // Mirror, (horizontal, vertical)
    oled.show();                                    // Send framebuffer, () → None
    DELAY_MS(1500);
    oled.set_flip(false, false);                    // Mirror, (horizontal, vertical)
    oled.set_color_order(false);                    // Colour sequence, (bgr)
    oled.show();                                    // Send framebuffer, () → None
    DELAY_MS(1500);
    oled.set_color_order(true);                     // Colour sequence, (bgr)
    oled.set_start_line(32);                        // RAM row shown at COM0, (line 0..127)
    DELAY_MS(1000);
    oled.set_start_line(0);                         // RAM row shown at COM0, (line 0..127)
    oled.set_display_offset(0);                     // Vertical COM shift, (offset 0..127)
    oled.set_multiplex(128);                        // Multiplex ratio, (ratio 16..128)
    oled.set_clock(0, 15);                          // Clock, (divide_code 0..10, osc 0..15)
    oled.set_phase_length(2, 8);                    // Phase lengths, (phase1, phase2)
    oled.set_second_precharge(8);                   // Second pre-charge, (period 1..15)
    oled.set_precharge_voltage(0x17);               // Pre-charge voltage, (value 0..31)
    oled.set_vcomh(5);                              // VCOMH, (value 0..7)
    oled.set_gray_linear();                         // Linear gray table, ()
    oled.set_vsl(false);                            // VSL source, (internal)
    oled.set_vdd_regulator(true);                   // VDD regulator, (internal)
    oled.set_gpio(0, 0);                            // GPIO modes, (gpio0, gpio1)
    oled.set_command_lock(false);                   // Command lock, (lock)

    oled.scroll_horizontal(true, 1, 0, 128, 1);     // Scroll setup, (right, columns, start_row, rows, interval 1..3)
    oled.scroll_start();                            // Start scrolling, ()
    DELAY_MS(4000);
    oled.scroll_stop();                             // Stop scrolling and redraw RAM, ()

    oled.sleep();                                   // Sleep, (deep=false)
    DELAY_MS(1000);
    oled.wake();                                    // Wake, ()
    oled.send_command(0xA6);                        // Raw command, (command, params, count)
    oled.display_off();                             // Display off, ()
    printf("done\r\n");

    while (true) {
        HAL_Delay(1000);
    }
}
