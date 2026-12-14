// PCD8544 complete example: 84 x 48 Nokia 5110 LCD module, NUCLEO-F411RE
// Wiring: DIN=PA7 (D11), CLK=PA5 (D13), CE=PB6 (D10), DC=PC7 (D9), RST=PA9 (D8).
// Complete: every Full method - drawing, contrast, modes, power-down.
#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "DisplayConnectionSTM32Cube.h"
#include "OutputPinSTM32Cube.h"
#include "InputPinSTM32Cube.h"
#include "PCD8544.h"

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
// MSB first. SPI1 is on APB2 (100 MHz): /32 gives 3.125 MHz, within the PCD8544
// limit of 4 MHz.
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

static void run(PCD8544Full<DisplayConnectionSTM32Cube>& lcd) {
    // Contrast troubleshooting: blank screen → VOP too low, solid black → too high; adjust
    // contrast first, then bias (many Nokia modules use bias 4).

    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                            // Clear framebuffer, () → void
                                                            // the panel is unchanged until show()
    lcd.fill(true);                                         // Fill framebuffer, (on=true) → void
                                                            // sets (or clears) every pixel
    lcd.fill(false);                                        // Fill framebuffer, (on=true) → void
    lcd.draw_rect(0, 0, 84, 48);                            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.draw_line(0, 0, 83, 47);                            // Draw line, (x0, y0, x1, y1, on=true) → void
                                                            // Bresenham line into the framebuffer
    lcd.draw_rect(6, 6, 20, 14, true, true);                // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
                                                            // filled rectangle
    lcd.set_pixel(42, 24, true);                            // Set pixel, (x, y, on=true) → void
    bool lit = lcd.get_pixel(42, 24);                       // Read framebuffer pixel, (x, y) → bool
                                                            // reads the framebuffer, not the panel
    static const uint8_t icon[8] = {0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42};
    lcd.blit(60, 16, icon, sizeof(icon));                   // Copy bitmap, (x, y multiple of 8, columns, len, height_pages=1) → bool
    lcd.show();                                             // Send framebuffer to the display, () → void
    DELAY_MS(2000);
    lcd.show_page(2);                                       // Send one framebuffer bank, (page 0..5) → void
                                                            // cheaper partial update of 8 rows

    // LCD drive: contrast (VOP) first, bias second.
    lcd.set_contrast(70);                                   // Set LCD voltage VOP, (value 0..90) → bool
                                                            // VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
    DELAY_MS(1000);
    lcd.set_contrast(60);                                   // Set LCD voltage VOP, (value 0..90) → bool
    lcd.set_bias(4);                                        // Set bias system, (bias 0..7) → bool
                                                            // 1/(11 - bias)
    DELAY_MS(1000);
    lcd.set_bias(3);                                        // Set bias system, (bias 0..7) → bool
    lcd.set_temp_coefficient(2);                            // Set VLCD temperature coefficient, (tc 0..3) → bool
                                                            // about 1, 9, 17, 24 mV/K
    lcd.set_temp_coefficient(0);                            // Set VLCD temperature coefficient, (tc 0..3) → bool

    // Display modes.
    lcd.set_invert(true);                                   // Invert display, (on) → void
                                                            // RAM is unchanged
    DELAY_MS(1000);
    lcd.set_invert(false);                                  // Invert display, (on) → void
    lcd.set_all_on(true);                                   // Force all segments on, (on) → void
                                                            // RAM is kept
    DELAY_MS(1000);
    lcd.set_all_on(false);                                  // Force all segments on, (on) → void
    lcd.set_display(false);                                 // Display on/off, (on) → void
                                                            // off blanks the panel; RAM and settings are kept
    DELAY_MS(1000);
    lcd.set_display(true);                                  // Display on/off, (on) → void

    // Power, maintenance and raw commands.
    lcd.sleep();                                            // Enter power-down, () → void
                                                            // blanks and zeroes the display RAM, keeps the framebuffer
    DELAY_MS(1000);
    lcd.wake();                                             // Leave power-down, () → void
                                                            // rewrites the RAM from the framebuffer
    lcd.refresh();                                          // Reset and restore the controller, () → void
                                                            // hardware reset, every cached setting, the picture
    const uint8_t nop = 0x00;
    lcd.send_command(&nop, 1);                              // Send raw command bytes, (bytes, len) → void
                                                            // leave the basic instruction set selected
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
    static PCD8544Full<DisplayConnectionSTM32Cube> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)

    if (!lcd.valid()) {
        printf("PCD8544 init failed (check wiring)\r\n");
        while (true) HAL_Delay(1000);
    }

    run(lcd);

    while (true) {
        HAL_Delay(1000);
    }
}
