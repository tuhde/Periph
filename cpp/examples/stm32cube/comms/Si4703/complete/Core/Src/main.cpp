#include <stdio.h>
#include <string.h>
#include <math.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "OutputPinSTM32Cube.h"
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

static void on_irq(uint8_t status) {
    (void)status;     // keep short: read registers only (see Si4703Full::SOURCE_*)
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x10);
    OutputPinSTM32Cube rst_pin(GPIOC, GPIO_PIN_7);                       // Create RST pin, (port=GPIOC, pin=GPIO_PIN_7 / D9) — active low
    Si4703Full::reset_2wire(rst_pin);                                    // Reset into 2-wire mode, (rst, sdio=nullptr) → void — static; method 2 wiring (GPIO1/GPIO3 strapped high)
                                                                         // with SDIO driven too (method 1) call it before the I2C bus is created
    Si4703Full fm(connection, 100.0f, 8);                                // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Full
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    bool ok = fm.found();                                                // Initialization check, () → bool — false if DEVICEID is not 0x1242
    printf("found=%d\r\n", ok ? 1 : 0);
    fm.set_frequency(97.5f);                                             // Tune to frequency, (frequency_mhz) → bool — nearest channel; false outside the band
    float f = fm.frequency();                                            // Read tuned frequency, () → float MHz
    printf("tuned %d kHz\r\n", (int)lroundf((f) * 1000.0f));
    fm.set_volume(10);                                                   // Set volume, (level 0-15) → void
    fm.mute(false);                                                      // Mute/unmute, (enable) → void
    float next;
    bool found_station = fm.seek(true, next);                            // Seek next station, (up=true, frequency_mhz) → bool
    (void)found_station;

    fm.configure(Si4703Full::BAND_US_EUROPE, Si4703Full::SPACE_100K, 50, false); // Configure tuner, (band, space, de_emphasis_us=50, seek_wrap=false) → void
                                                                         // re-tunes to the current frequency, limited to the new band
    fm.configure_seek(25, 4, 8);                                         // Set seek qualifiers, (threshold 0-127, snr 0-7, impulse 0-15) → void
    fm.set_mono(false);                                                  // Force mono/allow stereo, (enable) → void
    fm.set_softmute(true, 0, 0);                                         // Configure soft mute, (enable, rate 0-3, attenuation 0-3) → void
    fm.set_extended_volume_range(false);                                 // Lower the volume range by 30 dB, (enable) → void
    fm.set_stereo_blend(0);                                              // Stereo/mono blend range, (range 0-3) → void
    fm.set_agc(true);                                                    // Enable the AGC, (enable) → void
    fm.set_gpio(1, Si4703Full::GPIO_HIGH_Z);                             // Configure GPIO1..3, (pin, mode) → void

    uint8_t rssi = fm.signal_strength();                                 // Read RSSI, () → uint8_t dBuV 0-75
    bool stereo = fm.is_stereo();                                        // Stereo indicator, () → bool
    bool station = fm.is_station();                                      // Real station?, () → bool
    printf("rssi=%u stereo=%d station=%d\r\n", (unsigned)rssi, stereo ? 1 : 0, station ? 1 : 0);
    uint8_t part_dev, part_rev, part_fw;
    fm.part_info(part_dev, part_rev, part_fw);                           // Part identification, (device, revision, firmware) → void — device 1 = Si4702, 9 = Si4703
    printf("device=%u revision=%u firmware=%u\r\n", (unsigned)part_dev, (unsigned)part_rev, (unsigned)part_fw);

    if (fm.has_rds()) {                                                  // Si4703 only, () → bool
        fm.enable_rds(true);                                             // Enable RDS, (enable) → void
        HAL_Delay(1000);
        bool sync = fm.rds_synchronized();                               // RDS synchronised, () → bool
        bool ready = fm.rds_ready();                                     // RDS group ready, () → bool
        uint16_t ba, bb, bc, bd;
        if (fm.read_rds_group(ba, bb, bc, bd, 2)) {                      // Read raw RDS blocks, (a, b, c, d, max_errors=2) → bool
            printf("group B=%04X\r\n", (unsigned)bb);
        }
        (void)sync; (void)ready;
    }

    fm.enable_interrupt(Si4703Full::SOURCE_SEEK_TUNE_COMPLETE);          // Enable GPIO2 interrupt, (source) → void
    uint8_t pending = fm.poll_interrupt();                               // Pending sources, () → uint8_t SOURCE_* bits
    (void)pending;
    fm.on_interrupt(on_irq);                                             // Subscribe, (callback(uint8_t status)) → void — falling edge on connection.intPin() (none wired here)
    fm.off_interrupt();                                                  // Unsubscribe, () → void
    fm.disable_interrupt(Si4703Full::SOURCE_SEEK_TUNE_COMPLETE);         // Disable interrupt, (source) → void

    fm.standby(true, false);                                             // Power down, (enable, audio_high_impedance=false) → void
    HAL_Delay(10);
    fm.standby(false);                                                   // Power up and re-tune, (enable=false) → void
    while (true) HAL_Delay(1000);
}
