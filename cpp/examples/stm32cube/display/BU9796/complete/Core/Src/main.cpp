#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "BU9796.h"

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
    I2CConnectionSTM32Cube connection(&hi2c1, BU9796Minimal::I2C_ADDRESS);

    BU9796Full lcd(connection);                              // Create BU9796 Full driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool
                                                             // reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

    lcd.setSegment(3, 5);                                    // Set one segment, (seg 0–14, com 0–7, on) → bool
                                                             // updates the shadow RAM and writes that column
    printf("pixel 3/5: %d\r\n", lcd.getPixel(3, 5));           // Read shadow pixel, (seg 0–14, com 0–7) → bool
                                                             // no bus access
    const uint8_t raw[3] = {0xFF, 0x81, 0x42};
    lcd.writeRaw(0, raw, sizeof(raw));                       // Write display data, (address 0–14, data, len) → bool
                                                             // bit n = COMn; also copied into the shadow RAM
    lcd.update();                                            // Write whole shadow RAM, () → bool
                                                             // one transaction of 15 bytes
    lcd.clear();                                             // Clear all segments, () → bool
    lcd.setContrast(10);                                     // Set EVR, (evr 0–31) → bool
                                                             // V0 = 0.75 × VLCD at EVR 10
    lcd.setDuty(true);                                       // Set duty, (duty8) → bool
                                                             // true = 1/8 duty + 1/4 bias, false = 1/4 duty + 1/3 bias
    lcd.setFrameRate(71);                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool
                                                             // DISCTL plus the MODESET 200 Hz-mode bit
    lcd.setInversion(true);                                  // Set drive waveform, (line) → bool
                                                             // true = line inversion, false = frame inversion
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    lcd.allPixels(BU9796Full::PIXELS_NORMAL);                // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
                                                             // back to showing the RAM
    printf("REG1: 0x%02X\r\n", lcd.readRegister(1));           // Read register, (which 1–2) → int, -1 on error
    printf("REG2: 0x%02X\r\n", lcd.readRegister(2));           // Read register, (which 1–2) → int, -1 on error
                                                             // REG2 bit 2 = display on
    lcd.softwareReset();                                     // Software reset, () → bool
                                                             // display off, defaults restored, RAM kept
    lcd.update();                                            // Write whole shadow RAM, () → bool
    lcd.displayOn();                                         // Display on, () → bool
                                                             // waits two frames before returning
    lcd.displayOff();                                        // Display off, () → bool
    printf("done\r\n");
    while (true) HAL_Delay(1000);
}
