// ILI9341 demo example: 240 x 320 TFT module on a NUCLEO-F411RE.
//
// Test card and motion on a 240 x 320 panel: colour bars, ramps, frame, diagonals and L mark,
// bouncing square, hardware scroll and all four rotations.
//
// Wiring (3.3 V logic, no BUSY line):
//   SDA  = PA7 (D11, SPI1 MOSI)     SCL  = PA5 (D13, SPI1 SCK)
//   CS   = PB6 (D10)                DC   = PC7 (D9)
//   RES  = PA9 (D8)                 BL   = PA8 (D7)
//   VCC  = 3V3                      GND  = GND
// Progress goes to USART2 (ST-LINK virtual COM port, 115200 8N1).
#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "DisplayConnectionSTM32Cube.h"
#include "OutputPinSTM32Cube.h"
#include "InputPinSTM32Cube.h"
#include "ILI9341.h"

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
// MSB first. SPI1 is on APB2 (100 MHz): /16 gives 6.25 MHz; the ILI9341 allows
// up to 10 MHz writes (100 ns cycle).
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
    hspi1.Init.BaudRatePrescaler = SPI_BAUDRATEPRESCALER_16;
    hspi1.Init.FirstBit          = SPI_FIRSTBIT_MSB;
    hspi1.Init.TIMode            = SPI_TIMODE_DISABLE;
    hspi1.Init.CRCCalculation    = SPI_CRCCALCULATION_DISABLE;
    HAL_SPI_Init(&hspi1);
}

static const uint16_t PANEL_WIDTH = 240;

// White one-pixel frame, both diagonals and an L mark that belongs in the top-left
// corner (elsewhere means a wrong mirror_x).
static void frame(ILI9341Full<DisplayConnectionSTM32Cube>& tft) {
    int16_t right = tft.width() - 1, bottom = tft.height() - 1;
    tft.draw_rect(0, 0, tft.width(), tft.height(), tft.WHITE);  // Rectangle outline, (x, y, w, h, color) → void
    tft.draw_line(0, 0, right, bottom, tft.WHITE);              // Line, (x0, y0, x1, y1, color) → void
    tft.draw_line(0, bottom, right, 0, tft.WHITE);              // Line, (x0, y0, x1, y1, color) → void
    tft.fill_rect(4, 4, 6, 30, tft.RED);                        // Fill rectangle, (x, y, w, h, color) → void
    tft.fill_rect(4, 28, 18, 6, tft.RED);                       // Fill rectangle, (x, y, w, h, color) → void
}

static void run(ILI9341Full<DisplayConnectionSTM32Cube>& tft) {
    static uint16_t row[PANEL_WIDTH];

    uint32_t start = NOW_MS();
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    PRINT("full-screen fill: %lu ms\n", static_cast<unsigned long>(NOW_MS() - start));

    // Eight vertical colour bars in the top half
    const uint16_t bars[8] = {tft.WHITE, tft.YELLOW, tft.CYAN, tft.GREEN, tft.MAGENTA, tft.RED, tft.BLUE, tft.BLACK};
    int16_t bar = tft.width() / 8;
    for (uint8_t i = 0; i < 8; i++) {
        tft.fill_rect(i * bar, 0, bar, tft.height() / 2, bars[i]);  // Fill rectangle, (x, y, w, h, color) → void
    }

    // Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
    int16_t ramp_height = tft.height() / 8;
    static const uint8_t mask[4][3] = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {1, 1, 1}};
    for (uint8_t band = 0; band < 4; band++) {
        for (uint16_t x = 0; x < tft.width(); x++) {
            uint8_t level = static_cast<uint8_t>(static_cast<uint32_t>(x) * 255 / (tft.width() - 1));
            row[x] = tft.color565(level * mask[band][0], level * mask[band][1], level * mask[band][2]);
        }
        tft.begin_pixels(0, tft.height() / 2 + band * ramp_height, tft.width(), ramp_height);  // Open memory write, (x, y, w, h) → bool
        for (int16_t i = 0; i < ramp_height; i++) {
            tft.write_pixels(row, tft.width());             // Append pixels, (data, len) → void
        }
        tft.end_pixels();                                   // Close memory write, () → void
    }
    frame(tft);
    DELAY_MS(2000);

    // Bouncing 32 x 32 square: only its old position is erased
    const int16_t size = 32;
    int16_t x = 1, y = 1, dx = 3, dy = 2;
    for (uint16_t step = 0; step < 200; step++) {
        int16_t old_x = x, old_y = y;
        if (x + dx < 0 || x + dx > tft.width() - size) dx = -dx;
        if (y + dy < 0 || y + dy > tft.height() - size) dy = -dy;
        x += dx;
        y += dy;
        tft.fill_rect(old_x, old_y, size, size, tft.BLACK); // Fill rectangle, (x, y, w, h, color) → void
        tft.fill_rect(x, y, size, size, tft.YELLOW);        // Fill rectangle, (x, y, w, h, color) → void
        DELAY_MS(10);
    }

    // Scroll the whole picture once around in hardware
    tft.set_scroll_area(0, 0);                              // Scroll areas, (top=0, bottom=0) → void
    for (uint16_t offset = 0; offset <= tft.height(); offset++) {
        tft.scroll(offset);                                 // Scroll, (offset) → void
        DELAY_MS(8);
    }
    tft.scroll_off();                                       // Leave scroll mode, () → void

    // All four orientations, each with the frame and the corner mark at the logical origin
    for (uint8_t rotation = 0; rotation < 4; rotation++) {
        tft.set_rotation(rotation);                         // Orientation, (rotation 0..3) → void
        tft.fill(tft.BLACK);                                // Fill screen, (color) → void
        frame(tft);
        DELAY_MS(1500);
    }

    tft.sleep();                                            // Sleep, () → void
    PRINT("done\n");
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
    OutputPinSTM32Cube bl(GPIOA, GPIO_PIN_8);       // Backlight pin, (port, pin)

    DisplayConnectionSTM32Cube connection(&hspi1, &cs, &dc, &res, nullptr);  // Create display connection, (hspi, cs, dc, res, busy=none)
    connection.setBacklightPin(&bl);                // Attach backlight, (bl)
    static ILI9341Full<DisplayConnectionSTM32Cube> tft(connection);  // Create ILI9341 driver, (connection, rotation=0, mirror_x=true, invert=false, bgr=true)

    if (!tft.valid()) {
        printf("ILI9341 init failed (check wiring)\r\n");
        while (true) HAL_Delay(1000);
    }

    run(tft);

    while (true) {
        HAL_Delay(1000);
    }
}
