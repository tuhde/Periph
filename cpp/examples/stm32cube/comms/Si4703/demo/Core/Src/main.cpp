#include <stdio.h>
#include <string.h>
#include <math.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Si4703.h"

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
    I2CConnectionSTM32Cube connection(&hi2c1, 0x10);
    Si4703Full fm(connection, 100.0f, 8);                                // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Full
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    fm.set_frequency(87.5f);                                             // Tune to the bottom of the band, (frequency_mhz) → bool
    if (fm.has_rds()) fm.enable_rds(true);                               // Enable RDS on a Si4703, (enable) → void

    float best = 0.0f;
    uint8_t best_rssi = 0;
    float freq;
    while (fm.seek(true, freq)) {                                        // Seek next station, (up=true, frequency_mhz) → bool — false at the band limit
        uint8_t rssi = fm.signal_strength();                             // Read RSSI, () → uint8_t dBuV
        bool stereo = fm.is_stereo();                                    // Stereo indicator, () → bool
        char name[9] = "        ";
        if (fm.has_rds()) {
            // Program service name: group 0A/0B, two characters per segment (block B bits 1:0)
            uint32_t start = HAL_GetTick();
            bool seen[4] = {false, false, false, false};
            while (HAL_GetTick() - start < 3000 && !(seen[0] && seen[1] && seen[2] && seen[3])) {
                uint16_t ba, bb, bc, bd;
                if (fm.read_rds_group(ba, bb, bc, bd)) {                 // Read raw RDS blocks, (a, b, c, d, max_errors=2) → bool
                    if ((bb >> 12) == 0) {
                        uint8_t seg = bb & 0x03;
                        name[seg * 2] = (char)(bd >> 8);
                        name[seg * 2 + 1] = (char)(bd & 0xFF);
                        seen[seg] = true;
                    }
                }
                HAL_Delay(40);
            }
        }
        printf("%d kHz  RSSI=%u dBuV  %s  %s\r\n", (int)lroundf((freq) * 1000.0f), (unsigned)rssi, stereo ? "stereo" : "mono", name);
        if (rssi > best_rssi) { best_rssi = rssi; best = freq; }
    }

    if (best > 0.0f) {
        fm.set_volume(0);                                                // Set volume, (level 0-15) → void
        fm.set_frequency(best);
        for (uint8_t level = 0; level <= 10; level++) {   // fade in the strongest station
            fm.set_volume(level);
            HAL_Delay(200);
        }
        printf("strongest: %d kHz\r\n", (int)lroundf((best) * 1000.0f));
    }
    fm.standby(true);                                                    // Power down, (enable, audio_high_impedance=false) → void
    while (true) HAL_Delay(1000);
}
