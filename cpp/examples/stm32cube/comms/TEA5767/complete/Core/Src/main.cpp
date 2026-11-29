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
    TEA5767Full fm(connection, 100.0f);                        // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)
                                                               // writes all five control bytes and waits for the tuning to settle

    fm.set_frequency(97.5f);                                   // Tune to frequency, (frequency_mhz MHz) → bool
                                                               // computes the PLL word and blocks until the ready flag is set
    print_mhz("frequency: ", fm.frequency());                  // Read tuned frequency, () → float MHz
                                                               // converts the chip's actual PLL word back to MHz

    fm.mute(true);                                             // Mute/unmute, (enable)
                                                               // enable=true mutes both channels
    fm.mute(false);

    float found;
    if (fm.seek(true, found)) {                                // Seek next station, (up=true, &frequency_mhz) → bool
                                                               // autonomous search; false means the band limit was reached
        print_mhz("seek: ", found);
    }

    fm.configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_32K, true,
                 TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);
                                                               // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level) → bool
                                                               // recomputes the PLL word and re-tunes to the current frequency

    fm.set_mono(false);                                        // Force mono/allow stereo, (enable)
                                                               // false lets the stereo decoder work
    fm.set_channel_mute(false, false);                         // Mute single channels, (left, right)
                                                               // a muted channel also forces mono
    fm.set_soft_mute(true);                                    // Soft mute on/off, (enable)
                                                               // attenuates the audio as the signal gets weak
    fm.set_high_cut_control(true);                             // High cut control on/off, (enable)
                                                               // narrows the audio bandwidth on weak signals
    fm.set_stereo_noise_cancel(true);                          // Stereo noise cancelling on/off, (enable)
                                                               // blends stereo to mono on weak signals

    fm.set_port(1, false);                                     // Drive software port, (port 1–2, high) → bool
                                                               // open-collector output; high=true releases the pin
    fm.set_search_indicator(true);                             // Ready flag on SWPORT1, (enable)
                                                               // SWPORT1 then goes HIGH when a tuning completes

    OUT("ready: %d\r\n", fm.is_ready());                        // Check ready flag, () → bool
                                                               // true once the last preset or search has completed
    OUT("band limit: %d\r\n", fm.band_limit_reached());         // Check band limit flag, () → bool
                                                               // true if a search ran into the band edge
    OUT("stereo: %d\r\n", fm.is_stereo());                      // Check stereo indicator, () → bool
                                                               // true if the station is received in stereo
    OUT("level: %d\r\n", fm.signal_level());                    // Read level ADC, () → uint8_t 0–15
                                                               // about 3 dB per step, no absolute scale
    OUT("IF count: 0x%02X\r\n", fm.if_counter());               // Read IF counter, () → uint8_t 0–127
                                                               // about 0x37 (225 kHz) when on tune
    TEA5767Status s = fm.read_status();                        // Read all status fields, () → TEA5767Status
                                                               // one 5-byte read: frequency_mhz, ready, band_limit, stereo, signal_level, if_counter
    print_mhz("status frequency: ", s.frequency_mhz);

    fm.standby(true);                                          // Enter/leave standby, (enable)
                                                               // low-current mode; the bus stays active
    DELAY_MS(1000);
    fm.standby(false);

    while (true) HAL_Delay(1000);
}
