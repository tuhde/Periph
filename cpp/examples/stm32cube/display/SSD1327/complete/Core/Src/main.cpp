// SSD1327 complete example: SSD1327 128 x 128 16-gray OLED, STM32Cube HAL (NUCLEO-F411RE, I2C1)
// Wiring: SCL=PB8 (D15), SDA=PB9 (D14), A2=PB6, CD=PC7 (low), RST=PA9; A3 tied high -> 0x3C/0x3D; VDD = 3V3
// Module: 1.5" 128 x 128 16-gray OLED (SSD1327), I2C address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI); pull-ups 4.7 k to 3.3 V.
// Complete: every Full method - drawing, bitmaps, contrast, modes, flip, drive tuning, gray table, scroll, sleep.
#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "SSD1327.h"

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
    gpioInit.Pin       = GPIO_PIN_2 | GPIO_PIN_3;   // PA2=TX, PA3=RX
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
    gpioInit.Pin       = GPIO_PIN_8 | GPIO_PIN_9;   // PB8=SCL, PB9=SDA
    gpioInit.Mode      = GPIO_MODE_AF_OD;
    gpioInit.Pull      = GPIO_PULLUP;               // internal pull-up, in case the breakout has none
    gpioInit.Speed     = GPIO_SPEED_FREQ_HIGH;
    gpioInit.Alternate = GPIO_AF4_I2C1;
    HAL_GPIO_Init(GPIOB, &gpioInit);

    hi2c1.Instance             = I2C1;
    hi2c1.Init.ClockSpeed      = 400000;            // external pull-ups on SDA/SCL: 400 kHz
    hi2c1.Init.DutyCycle       = I2C_DUTYCYCLE_2;
    hi2c1.Init.OwnAddress1     = 0;
    hi2c1.Init.AddressingMode  = I2C_ADDRESSINGMODE_7BIT;
    hi2c1.Init.DualAddressMode = I2C_DUALADDRESS_DISABLE;
    hi2c1.Init.OwnAddress2     = 0;
    hi2c1.Init.GeneralCallMode = I2C_GENERALCALL_DISABLE;
    hi2c1.Init.NoStretchMode   = I2C_NOSTRETCH_DISABLE;
    HAL_I2C_Init(&hi2c1);
}

#define PRINT(...) printf(__VA_ARGS__)
#define DELAY_MS(ms) HAL_Delay(ms)

static void run(SSD1327Full& lcd) {
    static const uint8_t ring[8] = {0x3C, 0x42, 0x81, 0x81, 0x81, 0x81, 0x42, 0x3C};
    static const uint8_t grays[4] = {0x10, 0x32, 0x54, 0x76};
    static const uint8_t gamma[15] = {1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28};

    lcd.clear(0);                                   // Clear framebuffer, (gray=0)
    lcd.fill(3);                                    // Fill framebuffer, (gray=15)
    lcd.set_pixel(64, 64, 15);                      // Set pixel, (x, y, gray=15)
    PRINT("pixel(64,64) = %u\n", lcd.get_pixel(64, 64));  // Read framebuffer pixel, (x, y) -> gray 0..15
    lcd.draw_line(0, 0, 127, 127, 15);              // Draw line, (x0, y0, x1, y1, gray=15)
    lcd.draw_rect(10, 10, 50, 30, 12, false);       // Draw rectangle, (x, y, w, h, gray=15, fill=false)
    lcd.draw_rect(70, 10, 50, 30, 8, true);         // Draw filled rectangle, (x, y, w, h, gray=15, fill=false)
    lcd.blit(10, 60, ring, sizeof(ring), 8, 8, 15); // Copy 1-bpp bitmap, (x, y, data, len, w, h, gray=15)
    lcd.blit_gray(30, 60, grays, sizeof(grays), 8, 1);  // Copy 4-bpp bitmap, (x, y, data, len, w, h)
    lcd.show();                                     // Send framebuffer to the display, ()
    lcd.draw_rect(100, 100, 20, 20, 15, true);
    lcd.show_region(100, 100, 20, 20);              // Send a window only, (x, y, w, h)

    lcd.set_contrast(0x40);                         // Set contrast, (value 0..255)
    lcd.set_invert(true);                           // Invert display, (on)
    DELAY_MS(500);
    lcd.set_invert(false);
    lcd.set_all_on(1);                              // Test modes, (mode 0 normal, 1 all GS15, 2 all GS0)
    DELAY_MS(500);
    lcd.set_all_on(0);
    lcd.set_flip(true, false);                      // Mirror the picture, (horizontal, vertical)
    DELAY_MS(500);
    lcd.set_flip(false, false);
    lcd.set_remap(0x00);                            // Raw re-map byte, (value)
    lcd.set_start_line(0);                          // Display start line, (line 0..127)
    lcd.set_display_offset(0);                      // Display offset, (offset 0..127)
    lcd.set_multiplex(128);                         // Multiplex ratio, (ratio 16..128)
    lcd.set_clock(1, 0);                            // Clock, (divide 1..16, osc 0..15)
    lcd.set_phase_length(4, 7);                     // Phase lengths, (phase1 1..15, phase2 1..15)
    lcd.set_second_precharge(false, 4);             // Second pre-charge, (enable, period 1..15)
    lcd.set_precharge_voltage(5);                   // Pre-charge voltage, (value 0..8)
    lcd.set_vcomh(5);                               // VCOMH level, (value 0..7)
    lcd.set_gray_table(gamma);                      // Gray table, (15 strictly increasing widths 1..63, or nullptr)
    lcd.set_gray_table(nullptr);                    // Linear gray table
    lcd.set_vdd_regulator(true);                    // VDD regulator, (internal)
    lcd.set_external_vsl(false);                    // External VSL, (external)
    lcd.set_gpio(2);                                // GPIO pins, (mode 0..3)
    lcd.set_command_lock(false);                    // Command lock, (lock)
    static const uint8_t nop[1] = {0x84};
    lcd.send_command(nop, sizeof(nop));             // Raw command bytes, (bytes, len)
    lcd.set_display(true);                          // Display on/off, (on)

    lcd.set_scroll_horizontal(true, 0, 127, 0, 0, 63);  // Scroll setup, (right, start_row, end_row, interval 0..7, start_col=0, end_col=63)
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(3000);
    lcd.scroll_stop();                              // Stop scrolling and rewrite the RAM, ()
    lcd.sleep(true);                                // Enter sleep, (deep=true)
    DELAY_MS(1000);
    lcd.wake();                                     // Leave sleep, ()
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();

    I2CConnectionSTM32Cube conn(&hi2c1, 0x3C);      // Create I2C connection, (hi2c, addr=0x3C)
    static SSD1327Full lcd(conn);                    // Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)
    if (!lcd.valid()) {
        printf("SSD1327 init failed\r\n");
        while (true) HAL_Delay(1000);
    }
    run(lcd);
    while (true) {
        HAL_Delay(1000);
    }
}
