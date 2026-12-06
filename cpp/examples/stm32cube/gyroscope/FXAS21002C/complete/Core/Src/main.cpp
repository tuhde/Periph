#include <I2CConnectionSTM32Cube.h>
#include <FXAS21002C.h>
#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"

#include <math.h>
#include <stdint.h>

#define LOG(fmt, ...) printf(fmt "\r\n", ##__VA_ARGS__)
#define SLEEP_MS(ms) HAL_Delay(ms)
#define NOW_MS() HAL_GetTick()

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
int main() {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();

    I2CConnectionSTM32Cube conn(&hi2c1, 0x20);
    FXAS21002CFull gyro(conn);

    gyro.configure(200.0f, 500, 0, false);                       // Configure ADC, (odrHz, fullScaleDps, bandwidth 0-2, doubleRange) -> bool
    // sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

    gyro.setHighPass(true, 1);                                   // Set high-pass filter, (enable, cutoff 0-3) -> bool
    // enables the HPF with cutoff code 1

    gyro.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 16);             // Configure FIFO, (mode FIFO_OFF/FIFO_CIRCULAR/FIFO_STOP, watermark 0-32) -> bool
    // circular buffer with a watermark flag at 16 samples

    gyro.setRateThreshold(100.0f, 7, 5, true, false);            // Set rate threshold, (thresholdDps, axes mask, count, latch, clearOnBelow) -> void
    // flags |rate| above 100 dps on any axis for 5 samples, latched

    gyro.setInterruptPin(false, false);                          // Set INT pin electrical mode, (activeHigh, openDrain) -> void
    // INT pins active-low push-pull

    gyro.enableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD, 1); // Enable interrupt source, (source, pin 1/2) -> bool
    // routes the rate-threshold event to INT1

    gyro.setWrapToOne(false);                                    // Set auto-increment wrap, (enable) -> void
    // register pointer wraps to STATUS after OUT_Z_LSB

    LOG("WHO_AM_I: 0x%02X", gyro.whoAmI());                      // Read WHO_AM_I, () -> uint8_t
    // returns 0xD7

    LOG("temperature: %d degC", (int)gyro.temperature());        // Read temperature, () -> int8_t degC
    LOG("status: 0x%02X", gyro.readStatus());                    // Read DR_STATUS, () -> uint8_t

    static float fifo[32 * 3];
    while (true) {
        if (gyro.dataReady()) {                                  // Check data ready, () -> bool
            float x, y, z;
            gyro.gyro(x, y, z);                                  // Read angular rate, () -> rad/s
            float dx, dy, dz;
            gyro.gyroDps(dx, dy, dz);                            // Read angular rate, () -> deg/s
            int16_t rx, ry, rz;
            gyro.gyroRaw(rx, ry, rz);                            // Read raw counts, () -> int16_t x3
            LOG("rad/s=(%.3f,%.3f,%.3f) dps=(%.1f,%.1f,%.1f) raw=(%d,%d,%d)",
                (double)x, (double)y, (double)z, (double)dx, (double)dy, (double)dz, rx, ry, rz);
            if (gyro.fifoCount() >= 16) {                        // Read FIFO sample count, () -> uint8_t
                size_t n = gyro.readFifo(fifo, 32);              // Drain the FIFO, (buffer, maxSamples) -> size_t, rad/s
                LOG("FIFO: %u samples", (unsigned)n);
            }
            uint8_t flags = gyro.pollInterrupt();                // Read interrupt sources, () -> uint8_t
            if (flags & FXAS21002CFull::SOURCE_RATE_THRESHOLD) {
                LOG("rate threshold: 0x%02X", gyro.readRateThreshold()); // Read RT_SRC (clears latch), () -> uint8_t
            }
        }
        SLEEP_MS(10);
    }
}
