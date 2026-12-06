#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "PCF8577C.h"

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
    I2CConnectionSTM32Cube connection(&hi2c1, 0x3A);
    PCF8577CFull lcd(connection);                           // Create PCF8577C driver, (connection)

    // --- Segment walk: light S1…S32 one at a time ---
    // Each single-segment update changes the shadow copy and sends one 5-byte transaction.
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment(s, true);           // Set segment, (segment 1–32, on=true) → bool
        HAL_Delay(50);
    }
    lcd.clear();                            // Clear display, () → void

    // --- Two images, flipped with the BANK bit ---
    // Direct drive keeps two complete images (bank A = even, bank B = odd registers).
    // Loading a bank does not change what is shown; flipping to it sends only the
    // control byte, so the flip costs a single byte on the bus.
    lcd.write_segments(0x55555555);         // Write all segments, (bits 32-bit mask) → void
    lcd.write_bank(1, 0x2AAAAAAA);          // Load a display memory, (bank 0/1, bits 32-bit mask) → bool
    for (int i = 0; i <= 5; i++) {
        lcd.show_bank(i % 2);               // Display a bank, (bank 0/1) → bool
        HAL_Delay(500);
    }
    lcd.show_bank(0);                       // Display a bank, (bank 0/1) → bool
    lcd.clear();                            // Clear display, () → void

    // --- Duplex: walk S1…S32 on BP1, then on BP2 ---
    // Duplex drive doubles the capacity to 64 segments; even registers drive BP1, odd BP2.
    // The register layout is the same, so the data written above is still in place.
    lcd.set_mode(true);                     // Select drive mode, (duplex) → void
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment_duplex(s, 1, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
        HAL_Delay(50);
        lcd.set_segment_duplex(s, 1, false);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
    }
    for (int s = 1; s <= 32; s++) {
        lcd.set_segment_duplex(s, 2, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
        HAL_Delay(50);
        lcd.set_segment_duplex(s, 2, false);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → bool
    }

    // --- Finish: blank both backplanes, back to direct drive ---
    lcd.write_duplex(0, 0);                 // Write both backplanes, (bp1 mask, bp2 mask) → void
    lcd.set_mode(false);                    // Select drive mode, (duplex) → void
    lcd.clear();                            // Clear display, () → void

    printf("===DONE: 0 passed, 0 failed===\r\n");
    while (true) HAL_Delay(1000);
}
