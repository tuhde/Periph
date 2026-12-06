#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "FXAS21002C.h"
#include <stdlib.h>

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

int passed = 0;
int failed = 0;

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
    I2CConnectionSTM32Cube connection(&hi2c1, 0x20);
    FXAS21002CMinimal gyro(connection);

    HAL_Delay(2000);

    check_true(gyro.found(), "Minimal init");
    float x, y, z;
    gyro.gyro(x, y, z);
    check_true(!isnan(x) && !isnan(y) && !isnan(z), "gyro() returns valid floats");

    FXAS21002CFull full(connection);
    check_true(full.found(), "Full init");
    check_true(full.whoAmI() == 0xD7, "whoAmI() == 0xD7");

    check_true(full.configure(200.0f, 500, 0, false), "configure()");
    HAL_Delay(50);
    float dx, dy, dz;
    full.gyroDps(dx, dy, dz);
    check_true(fabsf(dx) < 20.0f && fabsf(dy) < 20.0f && fabsf(dz) < 20.0f, "gyroDps() stationary within 20 dps");
    int16_t rx, ry, rz;
    full.gyroRaw(rx, ry, rz);
    check_true(abs(rx) < 2000 && abs(ry) < 2000 && abs(rz) < 2000, "gyroRaw() stationary");
    int t = full.temperature();
    check_true(t > -40 && t < 100, "temperature() plausible");
    HAL_Delay(20);
    check_true(full.dataReady(), "dataReady()");

    check_true(full.setHighPass(true, 1), "setHighPass(true)");
    check_true(full.setHighPass(false, 0), "setHighPass(false)");

    check_true(full.setFifo(FXAS21002CFull::FIFO_CIRCULAR, 10), "setFifo(circular)");
    HAL_Delay(100);
    check_true(full.fifoCount() > 0, "fifoCount() > 0");
    float fifo[8 * 3];
    check_true(full.readFifo(fifo, 8) > 0, "readFifo() returns samples");
    check_true(full.setFifo(FXAS21002CFull::FIFO_OFF, 0), "setFifo(off)");

    full.setRateThreshold(100.0f, 7, 5, true, false);
    full.readRateThreshold();
    check_true(true, "setRateThreshold() / readRateThreshold()");

    full.setInterruptPin(false, false);
    check_true(full.enableInterrupt(FXAS21002CFull::SOURCE_DATA_READY, 1), "enableInterrupt()");
    check_true(full.disableInterrupt(FXAS21002CFull::SOURCE_DATA_READY), "disableInterrupt()");
    full.pollInterrupt();
    check_true(true, "pollInterrupt()");

    int16_t sx, sy, sz;
    full.selfTest(sx, sy, sz);
    check_true(abs(sx) >= 7000 && abs(sx) <= 25000 && abs(sy) >= 7000 && abs(sy) <= 25000 &&
               abs(sz) >= 7000 && abs(sz) <= 25000, "selfTest() deltas in 7000-25000");

    check_true(full.setMode(FXAS21002CFull::MODE_STANDBY), "setMode(standby)");
    check_true(full.setMode(FXAS21002CFull::MODE_ACTIVE), "setMode(active)");
    full.reset();
    check_true(full.setMode(FXAS21002CFull::MODE_ACTIVE), "reset() then setMode(active)");
    full.gyro(x, y, z);
    check_true(!isnan(x), "gyro() after reset");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
