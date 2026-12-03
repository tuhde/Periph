#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "PCF8566.h"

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
    I2CConnectionSTM32Cube connection(&hi2c1, 0x3E);
    PCF8566Full lcd(connection);                              // Create PCF8566 driver, (connection)
    const uint8_t* seg = PCF8566Full::SEVEN_SEG;
    uint32_t clock_s = 12u * 3600u;                         // no RTC: the clock starts at 12.00.00

    // --- Clock: HH.MM.SS once per second ---
    // Six digits in 1:4 mode take one byte each (two RAM columns per digit), so
    // one write_raw() from address 0 updates the whole time in one transaction;
    // from the 11th second on, a "set" press is simulated: the chip blinks the
    // display at 1 Hz by itself while the host keeps updating the RAM.
    for (int i = 0; i < 15; i++) {
        if (i == 10) lcd.set_blink(PCF8566Full::BLINK_1_HZ);  // Set blinking, (frequency 0–3, alternate_bank=false) → bool
        uint32_t hms[3] = {(clock_s / 3600u) % 24u, (clock_s / 60u) % 60u, clock_s % 60u};
        uint8_t data[6];
        for (int k = 0; k < 3; k++) {
            data[2 * k] = seg[hms[k] / 10];
            data[2 * k + 1] = seg[hms[k] % 10] | (k < 2 ? PCF8566Full::SEG_DP : 0);  // decimal points as separators
        }
        lcd.write_raw(0, data, sizeof(data));                 // Write raw display data, (address 0–23, data, len) → bool
        clock_s++;
        HAL_Delay(1000);
    }
    lcd.set_blink(PCF8566Full::BLINK_OFF);                    // Set blinking, (frequency 0–3, alternate_bank=false) → bool

    // --- Alternate-bank blinking in static mode ---
    // In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a
    // second image; with alternate-bank blinking the chip swaps the two banks
    // at the blink rate. Each byte covers eight segment outputs.
    lcd.set_mode(1, PCF8566Full::BIAS_1_2);                   // Set drive mode, (backplanes 1–4, bias=BIAS_1_3) → bool
    uint8_t cpb = lcd.columns_per_byte();                     // Columns per data byte, () → uint8_t
    (void)cpb;
    const uint8_t image_a[3] = {0x55, 0x55, 0x55};
    const uint8_t image_b[3] = {0xAA, 0xAA, 0xAA};
    lcd.set_bank(0, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.write_raw(0, image_a, sizeof(image_a));               // Write raw display data, (address 0–23, data, len) → bool
    lcd.set_bank(1, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.write_raw(0, image_b, sizeof(image_b));               // Write raw display data, (address 0–23, data, len) → bool
    lcd.set_blink(PCF8566Full::BLINK_1_HZ, true);             // Set blinking, (frequency 0–3, alternate_bank=false) → bool
    HAL_Delay(5000);

    // --- Shut down: power-saving, blank, clear ---
    // Power-saving needs the slower 21–48 kHz clock; then the display is blanked
    // and the RAM cleared, leaving the chip ready for the next start.
    lcd.set_blink(PCF8566Full::BLINK_OFF);                    // Set blinking, (frequency 0–3, alternate_bank=false) → bool
    lcd.set_bank(0, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
    lcd.set_power_saving(true);                               // Set power-saving mode, (on) → void
    lcd.disable();                                            // Disable the display, () → void
    lcd.clear();                                              // Clear the display RAM, () → void

    printf("===DONE: 0 passed, 0 failed===\r\n");
    while (true) HAL_Delay(1000);
}
