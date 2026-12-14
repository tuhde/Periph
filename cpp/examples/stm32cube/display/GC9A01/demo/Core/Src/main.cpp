// GC9A01 demo example: round 240 x 240 TFT module on a NUCLEO-F411RE.
//
// Analogue gauge: three colour bands, ticks every 6 degrees, a needle sweeping 270 degrees and an
// L mark left of the top centre (on the right means a wrong mirror_x); all four rotations.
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
#include "GC9A01.h"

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
// MSB first. SPI1 is on APB2 (100 MHz): /16 gives 6.25 MHz; the GC9A01 allows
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

// sin(0), sin(3), ... sin(90 degrees), scaled by 1000
static const int16_t SIN_TABLE[31] = {0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707,
                                      743, 777, 809, 839, 866, 891, 914, 934, 951, 966, 978, 988, 995, 999, 1000};

// 1000 * sin(deg) for multiples of 3 degrees.
static int32_t sin1000(int16_t deg) {
    deg %= 360;
    int32_t sign = 1;
    if (deg >= 180) {
        deg -= 180;
        sign = -1;
    }
    if (deg > 90) deg = 180 - deg;
    return sign * SIN_TABLE[deg / 3];
}

// Screen position `radius` pixels from the centre, clockwise from 12 o'clock.
static void point(int16_t deg, int16_t radius, int16_t& x, int16_t& y) {
    x = static_cast<int16_t>(120 + radius * sin1000(deg) / 1000);
    y = static_cast<int16_t>(120 - radius * sin1000(deg + 90) / 1000);
}

// Filled circle around the centre, one rectangle per row.
static void disc(GC9A01Full<DisplayConnectionSTM32Cube>& tft, int16_t radius, uint16_t color) {
    int32_t x = radius;
    for (int16_t dy = 0; dy <= radius; dy++) {
        while (x * x + static_cast<int32_t>(dy) * dy > static_cast<int32_t>(radius) * radius) x--;
        tft.fill_rect(120 - x, 120 - dy, 2 * x + 1, 1, color);  // Fill rectangle, (x, y, w, h, color) → void
        tft.fill_rect(120 - x, 120 + dy, 2 * x + 1, 1, color);  // Fill rectangle, (x, y, w, h, color) → void
    }
}

// Colour bands, ticks and the L mark.
static void face(GC9A01Full<DisplayConnectionSTM32Cube>& tft) {
    disc(tft, 119, tft.RED);
    disc(tft, 112, tft.YELLOW);
    disc(tft, 105, tft.GREEN);
    disc(tft, 98, tft.BLACK);
    for (int16_t deg = 0; deg < 360; deg += 6) {
        int16_t x0, y0, x1, y1;
        point(deg, deg % 30 == 0 ? 82 : 90, x0, y0);
        point(deg, 96, x1, y1);
        tft.draw_line(x0, y0, x1, y1, tft.WHITE);           // Line, (x0, y0, x1, y1, color) → void
    }
    tft.fill_rect(92, 44, 4, 20, tft.CYAN);                 // Fill rectangle, (x, y, w, h, color) → void
    tft.fill_rect(92, 60, 12, 4, tft.CYAN);                 // Fill rectangle, (x, y, w, h, color) → void
}

static void run(GC9A01Full<DisplayConnectionSTM32Cube>& tft) {
    uint32_t start = NOW_MS();
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    PRINT("full-screen fill: %lu ms\n", static_cast<unsigned long>(NOW_MS() - start));

    for (uint8_t rotation = 0; rotation < 4; rotation++) {
        tft.set_rotation(rotation);                         // Orientation, (rotation 0..3) → void
        face(tft);
        int16_t old_x = 120, old_y = 120;
        // 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
        for (int16_t i = 0; i <= 180; i++) {
            int16_t step = i <= 90 ? i : 180 - i;
            int16_t x, y;
            point(225 + 3 * step, 54, x, y);
            tft.draw_line(120, 120, old_x, old_y, tft.BLACK);  // Line, (x0, y0, x1, y1, color) → void
            tft.draw_line(120, 120, x, y, tft.WHITE);       // Line, (x0, y0, x1, y1, color) → void
            old_x = x;
            old_y = y;
            disc(tft, 6, tft.RED);
            DELAY_MS(10);
        }
        DELAY_MS(1000);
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
    static GC9A01Full<DisplayConnectionSTM32Cube> tft(connection);  // Create GC9A01 driver, (connection, rotation=0, mirror_x=true, invert=true, bgr=true)

    if (!tft.valid()) {
        printf("GC9A01 init failed (check wiring)\r\n");
        while (true) HAL_Delay(1000);
    }

    run(tft);

    while (true) {
        HAL_Delay(1000);
    }
}
