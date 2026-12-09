// SSD1675A complete example: SSD1675A / IL3897 e-paper panel (160 x 296), NUCLEO-F411RE (STM32Cube).
// Wiring: DIN=PA7 (D11, SPI1 MOSI), CLK=PA5 (D13, SPI1 SCK), CS=PB6 (D10), DC=PC7 (D9), RST=PA9 (D8), BUSY=PA8 (D7)
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
// Output goes to USART2 (ST-LINK virtual COM port, 115200 8N1).
#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "DisplayConnectionSTM32Cube.h"
#include "OutputPinSTM32Cube.h"
#include "InputPinSTM32Cube.h"
#include "SSD1675A.h"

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
// MSB first. SPI1 is on APB2 (100 MHz): /128 gives 0.78 MHz, well inside the
// 20 MHz write limit of the controller.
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
    hspi1.Init.BaudRatePrescaler = SPI_BAUDRATEPRESCALER_128;
    hspi1.Init.FirstBit          = SPI_FIRSTBIT_MSB;
    hspi1.Init.TIMode            = SPI_TIMODE_DISABLE;
    hspi1.Init.CRCCalculation    = SPI_CRCCALCULATION_DISABLE;
    HAL_SPI_Init(&hspi1);
}

// BUSY is a push-pull output of the controller: a plain floating input.
// InputPinSTM32Cube reads the pin as configured, so set it up here.
static void busy_pin_init(void) {
    GPIO_InitTypeDef gpioInit = {};
    gpioInit.Pin  = GPIO_PIN_8;                     // PA8 = BUSY (D7)
    gpioInit.Mode = GPIO_MODE_INPUT;
    gpioInit.Pull = GPIO_NOPULL;
    HAL_GPIO_Init(GPIOA, &gpioInit);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    spi1_init();
    busy_pin_init();

    OutputPinSTM32Cube cs(GPIOB, GPIO_PIN_6);       // Create CS# pin, (port, pin)
    OutputPinSTM32Cube dc(GPIOC, GPIO_PIN_7);       // Create D/C# pin, (port, pin)
    OutputPinSTM32Cube res(GPIOA, GPIO_PIN_9);      // Create RES# pin, (port, pin)
    InputPinSTM32Cube  busy(GPIOA, GPIO_PIN_8);     // Create BUSY pin, (port, pin)
    DisplayConnectionSTM32Cube connection(&hspi1, &cs, &dc, &res, &busy,
                                          DisplayWireMode::kSimplex, 10000);  // Create display connection, (hspi, cs, dc, res, busy, wireMode, resetPulseUs=200 µs)
    typedef SSD1675AFull<DisplayConnectionSTM32Cube> Epd;
    Epd epd(connection, 160, 296);                                             // Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printf("SSD1675A init failed: BUSY never went low\r\n");
        while (true) HAL_Delay(1000);
    }

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
                                                                               // B/W plane white, red plane empty
    epd.set_pixel(5, 5, Epd::BLACK);                                           // Set pixel, (x, y, color=BLACK) → bool
                                                                               // clears the B/W bit for that pixel
    epd.draw_rect(20, 20, 100, 60, Epd::RED, true);                            // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                               // filled red block, allocates the red plane
    epd.draw_line(0, 0, 159, 295, Epd::BLACK);                                 // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                               // Bresenham diagonal
    static const uint8_t box[4] = {0xFF, 0x81, 0x81, 0xFF};
    epd.blit(130, 20, box, 8, 4);                                              // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                               // 8 x 4 box, MSB first
    uint8_t colour = epd.get_pixel(30, 30);                                    // Read framebuffer pixel, (x, y) → colour
                                                                               // RED here
    epd.set_flip(false, false);                                                // Mirror output, (horizontal, vertical)
                                                                               // data entry X+/Y+, the default orientation
    epd.set_temperature(25.0f);                                                // Set OTP waveform temperature, (celsius °C)
                                                                               // host value, written to the temperature register (0x1A) before each update
    epd.show();                                                                // Update display, () → bool
                                                                               // writes both planes, updates, waits for BUSY
    epd.draw_rect(40, 40, 80, 40, Epd::BLACK, true);                           // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                               // changes the framebuffer only
    epd.show_region(40, 40, 80, 40);                                           // Write a RAM window and update, (x, y, w, h) → bool
                                                                               // less SPI traffic, same refresh time
    epd.refresh();                                                             // Update from RAM, () → bool
                                                                               // re-runs the update without writing RAM
    bool ready = epd.wait_busy(1000);                                          // Wait for BUSY low, (timeout_ms) → bool
                                                                               // false when BUSY stays high

    // The settings below are not followed by a refresh: voltages and waveforms are
    // panel specific, and wake() restores the initialisation values.
    epd.set_gate_scan(false, false, false);                                    // Set gate scan order, (gd, sm, tb, start=0)
                                                                               // driver output control B[2:0] = 0
    epd.set_gate_voltage(21.0f);                                               // Set VGH, (volts 10–21 V)
                                                                               // 0.5 V steps
    epd.set_source_voltage(15.0f, 5.0f, -15.0f);                               // Set source voltages, (vsh1 V, vsh2 V, vsl V) → bool
                                                                               // the power-on values
    epd.set_vcom(-2.0f);                                                       // Set VCOM, (volts -0.2 – -3.0 V)
                                                                               // 0.1 V steps
    epd.set_border(0x05);                                                      // Set border waveform, (value)
                                                                               // border follows the white LUT
    epd.set_soft_start(0x8B, 0x9C, 0x96, 0x0F);                                // Set booster soft start, (a, b, c, d)
                                                                               // the power-on values
    epd.use_external_sensor(false);                                            // Select temperature source, (enabled)
                                                                               // false: host temperature; true: I2C sensor on TSCL/TSDA
    epd.set_frame_timing(48, 10);                                              // Set frame timing, (dummy_lines, gate_width)
                                                                               // power-on values: 50 Hz at 296 lines
    epd.use_otp_waveform();                                                    // Use the OTP waveform, ()
                                                                               // back to the waveform selected by the temperature
    static const uint8_t lut[70] = {0};
    epd.write_lut(lut, sizeof(lut));                                           // Load a user waveform, (lut, len 70 or 76) → bool
                                                                               // placeholder: use the panel maker's table
    epd.send_command(0x7F);                                                    // Send raw command, (command, data=nullptr, len=0)
                                                                               // NOP
    epd.sleep(false);                                                          // Enter deep sleep, (retain_ram=true) → bool
                                                                               // mode 2: RAM content is lost
    epd.wake();                                                                // Reset and re-initialise, () → bool
                                                                               // framebuffer kept, OTP waveform restored
    epd.sleep();                                                               // Enter deep sleep, (retain_ram=true) → bool
                                                                               // leave the controller powered down
    PRINT("colour %u, ready %d\n", colour, ready ? 1 : 0);
    PRINT("===DONE: 0 passed, 0 failed===\n");

    while (true) {
        HAL_Delay(1000);
    }
}
