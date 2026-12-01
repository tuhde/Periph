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

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\r\n", label); passed++; }
    else       { printf("FAIL %s\r\n", label); failed++; }
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();

    I2CConnectionSTM32Cube connection(&hi2c1, BU9796Minimal::I2C_ADDRESS);
    BU9796Minimal lcd(connection);                           // Create BU9796 driver, (connection)
    check_true(lcd.init(), "init");                          // Run start sequence, () → bool

    bool ok = lcd.setSegment(0, 0) && lcd.setSegment(14, 7); // Set one segment, (seg, com, on) → bool
    const uint8_t raw[2] = {0xFF, 0x81};
    ok = ok && lcd.writeRaw(5, raw, 2) && lcd.update() && lcd.clear();
    check_true(ok, "write_segments");

    BU9796Full full(connection);                             // Create BU9796 Full driver, (connection)
    full.init();
    check_true((full.readRegister(2) & 0x04) != 0, "reg2_display_on");  // Read register, (which 1–2) → int
    check_true((full.readRegister(2) & 0x30) == 0x20, "reg2_fixed_bits");

    full.setContrast(17);                                    // Set EVR, (evr 0–31) → bool
    check_true((full.readRegister(1) & 0x1F) == 17, "reg1_evr");
    full.setContrast(0);
    check_true((full.readRegister(1) & 0x1F) == 0, "reg1_evr_zero");

    full.setDuty(false);                                     // Set duty, (duty8) → bool
    bool dutyQuarter = (full.readRegister(1) & 0x40) != 0;
    full.setDuty(true);
    check_true(dutyQuarter && (full.readRegister(1) & 0x40) == 0, "reg1_duty");

    full.setFrameRate(233);                                  // Set frame frequency, (hz) → bool
    check_true((full.readRegister(1) & 0x80) != 0, "reg1_frsel");
    full.setFrameRate(50);
    check_true((full.readRegister(2) >> 6) == 3 && (full.readRegister(1) & 0x80) == 0, "reg2_frame_frequency");
    full.setFrameRate(80);

    full.allPixels(BU9796Full::PIXELS_ON);                   // All-pixel mode, (mode) → bool
    check_true((full.readRegister(2) & 0x03) == 0x02, "reg2_apon");
    full.allPixels(BU9796Full::PIXELS_OFF);
    check_true((full.readRegister(2) & 0x03) == 0x01, "reg2_apoff");
    full.allPixels(BU9796Full::PIXELS_NORMAL);
    check_true((full.readRegister(2) & 0x03) == 0, "reg2_normal");

    full.setInversion(true);                                 // Set drive waveform, (line) → bool
    int line = full.readRegister(2) & 0x08;
    full.setInversion(false);
    check_true(line != (full.readRegister(2) & 0x08), "reg2_waveform_toggles");

    full.displayOff();                                       // Display off, () → bool
    check_true((full.readRegister(2) & 0x04) == 0, "reg2_display_off");
    full.displayOn();                                        // Display on, () → bool

    full.setSegment(4, 3);
    check_true(full.getPixel(4, 3) && !full.getPixel(4, 2), "get_pixel");  // Read shadow pixel, (seg, com) → bool

    full.softwareReset();                                    // Software reset, () → bool
    check_true((full.readRegister(2) & 0x04) == 0, "software_reset_display_off");
    full.update();
    full.displayOn();
    check_true((full.readRegister(2) & 0x04) != 0, "display_on_after_reset");
    full.displayOff();

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
