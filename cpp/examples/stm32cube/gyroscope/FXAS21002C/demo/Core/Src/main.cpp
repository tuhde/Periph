#include <I2CConnectionSTM32Cube.h>
#include <FXAS21002C.h>
#include <stdio.h>
#include <math.h>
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

    // --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
    // 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
    // hand rotation; LPF code 0 keeps the widest bandwidth.
    gyro.configure(200.0f, 500, 0, false);                       // Configure ADC, (odrHz, fullScaleDps, bandwidth 0-2, doubleRange) -> bool

    // --- Calibrate the zero-rate offset (keep the device still) ---
    // Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
    LOG("Calibrating, keep the device stationary...");
    float sumX = 0, sumY = 0, sumZ = 0;
    for (int i = 0; i < 200; i++) {
        while (!gyro.dataReady()) SLEEP_MS(1);                   // Check data ready, () -> bool
        float x, y, z;
        gyro.gyro(x, y, z);                                      // Read angular rate, () -> rad/s
        sumX += x; sumY += y; sumZ += z;
    }
    float offX = sumX / 200, offY = sumY / 200, offZ = sumZ / 200;
    LOG("offsets: x=%.5f y=%.5f z=%.5f rad/s", (double)offX, (double)offY, (double)offZ);

    // --- Integrate yaw for 10 s, flag shakes ---
    // Accumulate the offset-corrected z rate over the measured step time and print
    // the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
    float yaw = 0.0f;
    uint32_t last = NOW_MS();
    uint32_t nextPrint = last + 1000;
    uint32_t end = last + 10000;
    while ((int32_t)(end - last) > 0) {
        if (gyro.dataReady()) {
            float x, y, z;
            gyro.gyro(x, y, z);
            uint32_t now = NOW_MS();
            yaw += (z - offZ) * (float)(now - last) * 1e-3f;
            last = now;
            if (sqrtf(x * x + y * y + z * z) > 3.0f) LOG("SHAKE");
            if ((int32_t)(now - nextPrint) >= 0) {
                LOG("yaw = %.3f rad", (double)yaw);
                nextPrint += 1000;
            }
        } else {
            SLEEP_MS(1);
        }
    }

    // --- Rate-threshold events ---
    // Trigger at 100 dps on all axes with a 5-sample debounce and report the events
    // through pollInterrupt for 5 s.
    gyro.setRateThreshold(100.0f, 7, 5, true, false);            // Set rate threshold, (thresholdDps, axes mask, count, latch, clearOnBelow) -> void
    gyro.enableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD, 1); // Enable interrupt source, (source, pin 1/2) -> bool
    uint32_t until = NOW_MS() + 5000;
    while ((int32_t)(until - NOW_MS()) > 0) {
        if (gyro.pollInterrupt() & FXAS21002CFull::SOURCE_RATE_THRESHOLD) { // Read interrupt sources, () -> uint8_t
            LOG("rate threshold event: RT_SRC=0x%02X", gyro.readRateThreshold()); // Read RT_SRC (clears latch), () -> uint8_t
        }
        SLEEP_MS(50);
    }
    gyro.disableInterrupt(FXAS21002CFull::SOURCE_RATE_THRESHOLD); // Disable interrupt source, (source) -> bool

    // --- Temperature and self-test ---
    // The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
    LOG("temperature: %d degC", (int)gyro.temperature());        // Read temperature, () -> int8_t degC
    int16_t sx, sy, sz;
    gyro.selfTest(sx, sy, sz);                                   // Run self-test, () -> count deltas
    LOG("self-test deltas: x=%d y=%d z=%d", sx, sy, sz);

    // --- Drain the FIFO in circular mode ---
    // Let the FIFO fill for 100 ms, then read everything it holds.
    gyro.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 0);              // Configure FIFO, (mode, watermark 0-32) -> bool
    SLEEP_MS(100);
    static float fifo[32 * 3];
    LOG("FIFO holds %u samples", (unsigned)gyro.fifoCount());    // Read FIFO sample count, () -> uint8_t
    LOG("drained %u samples", (unsigned)gyro.readFifo(fifo, 32)); // Drain the FIFO, (buffer, maxSamples) -> size_t, rad/s
    gyro.setFifo(FXAS21002CFull::FIFO_OFF, 0);
}
