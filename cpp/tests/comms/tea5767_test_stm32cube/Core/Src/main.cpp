#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "TEA5767.h"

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


#define OUT printf
#define DELAY_MS(ms) HAL_Delay(ms)


static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { OUT("PASS %s\r\n", label); passed++; }
    else      { OUT("FAIL %s\r\n", label); failed++; }
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x60);
    TEA5767Full fm(connection, 100.0f);

    check_true(fm.is_ready(), "is_ready after init");
    float f = fm.frequency();
    check_true(f > 99.9f && f < 100.1f, "frequency near 100.0 MHz");

    check_true(fm.set_frequency(97.5f), "set_frequency accepts 97.5 MHz");
    f = fm.frequency();
    check_true(f > 97.4f && f < 97.6f, "set_frequency: frequency near 97.5 MHz");
    check_true(!fm.set_frequency(120.0f), "set_frequency rejects 120 MHz");

    TEA5767Status s = fm.read_status();
    check_true(s.signal_level <= 15, "signal_level in range");
    check_true(s.if_counter <= 127, "if_counter in range");

    fm.mute(true);
    fm.mute(false);
    f = fm.frequency();
    check_true(f > 97.4f && f < 97.6f, "mute/unmute keeps frequency");

    float found = 0.0f;
    bool ok = fm.seek(true, found);
    f = fm.frequency();
    check_true(!ok || (f > found - 0.06f && f < found + 0.06f), "seek: frequency matches chip");

    check_true(fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, false,
                            TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID),
               "configure: low-side injection");
    fm.set_frequency(100.0f);
    f = fm.frequency();
    check_true(f > 99.9f && f < 100.1f, "low-side injection: frequency near 100.0 MHz");
    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);

    fm.standby(true);
    DELAY_MS(10);
    fm.standby(false);
    check_true(fm.is_ready(), "after standby cycle: is_ready");

    OUT("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
