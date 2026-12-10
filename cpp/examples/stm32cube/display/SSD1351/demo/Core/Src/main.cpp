// SSD1351 demo example: Waveshare 1.5inch RGB OLED on a NUCLEO-F411RE.
//
// Demo: a colour test card — colour bars, gray and RGB ramps, a master contrast fade, two inverse flashes and a scroll.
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

    // --- Draw the test card into the framebuffer ---
    // Eight 16-pixel colour bars in the top half, a 128-step gray ramp and a 64-step red/green/blue
    // ramp in the bottom half show that all channels and the 5-6-5 depth work; the one-pixel frame
    // shows that the whole 128 x 128 area is addressed.
    static const uint16_t bars[8] = {
        Chip::WHITE, Chip::YELLOW, Chip::CYAN, Chip::GREEN, Chip::MAGENTA, Chip::RED, Chip::BLUE, Chip::BLACK
    };
    oled.clear(Chip::BLACK);                        // Fill framebuffer, (color=BLACK)
    for (int16_t x = 0; x < 128; x++) {
        oled.draw_rect(x, 1, 1, 62, bars[x / 16], true);  // Software rectangle, (x, y, w, h, color, fill=false)
        uint8_t g = static_cast<uint8_t>(x * 255 / 127);
        oled.draw_rect(x, 66, 1, 20, Chip::rgb(g, g, g), true);  // Software rectangle, (x, y, w, h, color, fill=false)
    }
    for (int16_t x = 0; x < 64; x++) {
        uint8_t v = static_cast<uint8_t>(x * 255 / 63);
        oled.draw_rect(2 * x, 88, 2, 12, Chip::rgb(v, 0, 0), true);   // Software rectangle, (x, y, w, h, color, fill=false)
        oled.draw_rect(2 * x, 100, 2, 12, Chip::rgb(0, v, 0), true);  // Software rectangle, (x, y, w, h, color, fill=false)
        oled.draw_rect(2 * x, 112, 2, 14, Chip::rgb(0, 0, v), true);  // Software rectangle, (x, y, w, h, color, fill=false)
    }
    oled.draw_rect(0, 0, 128, 128, Chip::WHITE);    // Software rectangle, (x, y, w, h, color, fill=false)
    oled.draw_line(0, 0, 127, 127, Chip::WHITE);    // Software line, (x0, y0, x1, y1, color)

    // --- Send it once and time the transfer ---
    uint32_t t0 = NOW_MS();
    oled.show();                                    // Send framebuffer, () → None
    PRINT("show() took %lu ms\n", static_cast<unsigned long>(NOW_MS() - t0));
    DELAY_MS(2000);

    // --- Fade the master contrast down and back up ---
    for (int i = 0; i < 32; i++) {
        oled.set_master_contrast(static_cast<uint8_t>(i < 16 ? 16 - i : i - 15));  // Master contrast, (n 1..16) n/16
        DELAY_MS(80);
    }

    // --- Flash the inverse mode twice ---
    for (int i = 0; i < 2; i++) {
        oled.set_display_mode(Chip::MODE_INVERSE);  // Display mode, (mode)
        DELAY_MS(400);
        oled.set_display_mode(Chip::MODE_NORMAL);   // Display mode, (mode)
        DELAY_MS(400);
    }

    // --- Scroll the test card ---
    // The chip scrolls its own RAM; stopping it rewrites the RAM from the framebuffer.
    oled.scroll_horizontal(true, 1, 0, 128, 1);     // Scroll setup, (right, columns, start_row, rows, interval 1..3)
    oled.scroll_start();                            // Start scrolling, ()
    DELAY_MS(5000);
    oled.scroll_stop();                             // Stop scrolling and redraw RAM, ()
    DELAY_MS(1000);

    // --- Power down ---
    oled.sleep();                                   // Sleep, (deep=false)
    printf("done\r\n");

    while (true) {
        HAL_Delay(1000);
    }
}
