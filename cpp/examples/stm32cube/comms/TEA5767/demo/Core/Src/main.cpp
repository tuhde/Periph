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

// Prints a frequency in MHz as "ddd.dd" with integer formatting only
// (printk and some embedded printf builds have no float support).
static void print_mhz(const char* label, float mhz) {
    int centi = (int)(mhz * 100.0f + 0.5f);
    OUT("%s%d.%02d MHz\r\n", label, centi / 100, centi % 100);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x60);
    TEA5767Full fm(connection, 87.5f);                         // Create TEA5767 driver, (connection, frequency_mhz=87.5 MHz)

    // --- Scan the US/Europe band from the bottom ---
    // Each seek starts one 100 kHz step above the current station and stops on
    // the next one; false means the search ran into the top of the band.
    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);  // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level) → bool
    fm.set_frequency(87.5f);                                   // Tune to frequency, (frequency_mhz MHz) → bool
    fm.mute(true);                                             // Mute/unmute, (enable)

    int count = 0;
    float best = 0.0f;
    int best_score = -1;
    float freq;
    while (fm.seek(true, freq)) {                              // Seek next station, (up=true, &frequency_mhz) → bool
        // --- Let the stereo decoder lock, then log the station ---
        // The IF counter should read about 0x37 (225 kHz); counts outside
        // 0x31-0x3E hint that the search stopped beside the carrier.
        DELAY_MS(200);
        TEA5767Status s = fm.read_status();                    // Read all status fields, () → TEA5767Status
        char bar[16];
        int i = 0;
        for (; i < s.signal_level && i < 15; i++) bar[i] = '#';
        bar[i] = '\0';
        int centi = (int)(freq * 100.0f + 0.5f);
        bool off_tune = s.if_counter < 0x31 || s.if_counter > 0x3E;
        OUT("%3d.%02d MHz  level %2d %-15s %-6s  IF 0x%02X%s\r\n", centi / 100, centi % 100,
            s.signal_level, bar, s.stereo ? "STEREO" : "mono", s.if_counter,
            off_tune ? "  off-tune?" : "");
        count++;
        int score = s.signal_level * 2 + (s.stereo ? 1 : 0);
        if (score > best_score) { best_score = score; best = freq; }
    }
    OUT("Scan complete: %d station(s) found\r\n", count);

    // --- Play the best station: strongest level, stereo wins ties ---
    if (count > 0) {
        fm.set_frequency(best);                                // Tune to frequency, (frequency_mhz MHz) → bool
        fm.mute(false);                                        // Mute/unmute, (enable)
        print_mhz("Now playing ", best);
    }

    while (true) HAL_Delay(1000);
}
