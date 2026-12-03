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
                                                              // 1:4 mux, 1/3 bias, display on, RAM cleared
    const uint8_t* seg = PCF8566Full::SEVEN_SEG;
    lcd.set_digit_7seg(0, seg[1] | PCF8566Full::SEG_DP);      // Write one digit, (position 0–11, segments) → bool
                                                              // "1." at RAM column 0 (two columns per digit)
    const uint8_t two_three[2] = {seg[2], seg[3]};
    lcd.write_raw(2, two_three, sizeof(two_three));           // Write raw display data, (address 0–23, data, len) → bool
                                                              // "23" at columns 2–5, one byte per digit in 1:4 mode
    HAL_Delay(1000);
    lcd.disable();                                            // Disable the display, () → void
                                                              // blanks the panel, RAM is kept
    HAL_Delay(1000);
    lcd.enable();                                             // Enable the display, () → void
                                                              // shows the RAM contents again
    lcd.set_blink(PCF8566Full::BLINK_2_HZ);                   // Set blinking, (frequency 0–3, alternate_bank=false) → bool
                                                              // blinks the whole display at about 2 Hz
    HAL_Delay(2000);
    lcd.set_blink(PCF8566Full::BLINK_OFF);                    // Set blinking, (frequency 0–3, alternate_bank=false) → bool
                                                              // stops blinking
    lcd.set_power_saving(true);                               // Set power-saving mode, (on) → void
                                                              // LP = 1: lower current, needs the slower clock
    lcd.set_power_saving(false);                              // Set power-saving mode, (on) → void
                                                              // back to normal mode
    lcd.device_select(0);                                     // Select device, (subaddress 0–7) → bool
                                                              // subaddress counter for cascaded drivers
    lcd.set_mode(1, PCF8566Full::BIAS_1_2);                   // Set drive mode, (backplanes 1–4, bias=BIAS_1_3) → bool
                                                              // static drive, 1/2 bias; E and LP are kept
    uint8_t cpb = lcd.columns_per_byte();                     // Columns per data byte, () → uint8_t
                                                              // 8 in static mode
    (void)cpb;
    lcd.set_bank(1, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
                                                              // write to bank 1 while bank 0 stays displayed
    lcd.set_bank(0, 0);                                       // Select RAM banks, (input_bank 0/1, output_bank 0/1) → bool
                                                              // write to and display bank 0
    lcd.set_mode(4, PCF8566Full::BIAS_1_3);                   // Set drive mode, (backplanes 1–4, bias=BIAS_1_3) → bool
                                                              // back to 1:4 multiplex, 1/3 bias
    lcd.clear();                                              // Clear the display RAM, () → void
                                                              // zero bytes over all 24 columns

    printf("===DONE: 0 passed, 0 failed===\r\n");
    while (true) HAL_Delay(1000);
}
