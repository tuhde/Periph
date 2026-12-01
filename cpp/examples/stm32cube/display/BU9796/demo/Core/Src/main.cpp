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

// Segment tester: lights every segment one by one (all SEG x COM, 100 ms
// each), flashes all pixels on and off, sweeps the contrast through EVR 0-31,
// steps through the 80/71/64/50 Hz frame rates, toggles line/frame inversion,
// prints REG1 and REG2 after each change and finishes with the display off.

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, BU9796Minimal::I2C_ADDRESS);

    BU9796Full lcd(connection);                              // Create BU9796 Full driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool

    // --- Walk every segment ---
    // Each SEG x COM crossing is one bit of the 15-byte RAM; lighting them one
    // at a time shows which glass segment hangs on which driver pin.
    for (uint8_t seg = 0; seg < BU9796Full::SEGMENTS; seg++) {
        for (uint8_t com = 0; com < BU9796Full::COMMONS; com++) {
            lcd.setSegment(seg, com, true);                  // Set one segment, (seg 0–14, com 0–7, on) → bool
            HAL_Delay(100);
            lcd.setSegment(seg, com, false);                 // Clear one segment, (seg 0–14, com 0–7, on) → bool
        }
    }
    printf("after walk       REG1=0x%02X REG2=0x%02X\r\n", lcd.readRegister(1), lcd.readRegister(2));  // Read register, (which 1–2) → int

    // --- All pixels on / off ---
    // APCTL overrides the RAM without touching it.
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    HAL_Delay(1000);
    lcd.allPixels(BU9796Full::PIXELS_OFF);                   // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    HAL_Delay(1000);
    lcd.allPixels(BU9796Full::PIXELS_ON);                    // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    printf("all pixels on    REG1=0x%02X REG2=0x%02X\r\n", lcd.readRegister(1), lcd.readRegister(2));

    // --- Contrast sweep ---
    // EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 x VLCD.
    for (uint8_t evr = 0; evr < 32; evr++) {
        lcd.setContrast(evr);                                // Set EVR, (evr 0–31) → bool
        HAL_Delay(100);
    }
    lcd.setContrast(0);                                      // Set EVR, (evr 0–31) → bool
    printf("contrast 0       REG1=0x%02X REG2=0x%02X\r\n", lcd.readRegister(1), lcd.readRegister(2));

    // --- Frame frequencies ---
    // Lower frame rates save power but may flicker.
    const uint16_t rates[4] = {80, 71, 64, 50};
    for (uint16_t hz : rates) {
        lcd.setFrameRate(hz);                                // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool
        HAL_Delay(1000);
        printf("%u Hz           REG1=0x%02X REG2=0x%02X\r\n", hz, lcd.readRegister(1), lcd.readRegister(2));
    }
    lcd.setFrameRate(80);                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → bool

    // --- Inversion mode ---
    lcd.setInversion(true);                                  // Set drive waveform, (line) → bool
    printf("line inversion   REG1=0x%02X REG2=0x%02X\r\n", lcd.readRegister(1), lcd.readRegister(2));
    HAL_Delay(1000);
    lcd.setInversion(false);                                 // Set drive waveform, (line) → bool
    printf("frame inversion  REG1=0x%02X REG2=0x%02X\r\n", lcd.readRegister(1), lcd.readRegister(2));

    lcd.allPixels(BU9796Full::PIXELS_NORMAL);                // All-pixel mode, (PIXELS_NORMAL/ON/OFF) → bool
    lcd.displayOff();                                        // Display off, () → bool
    printf("display off      REG1=0x%02X REG2=0x%02X\r\n", lcd.readRegister(1), lcd.readRegister(2));
    while (true) HAL_Delay(1000);
}
