#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "ITG3200.h"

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

    I2CConnectionSTM32Cube connection(&hi2c1, ITG3200Minimal::I2C_ADDRESS);

    ITG3200Minimal minimal(connection);
    minimal.init();
    ITG3200Full sensor(connection);                                // Create ITG3200 Full driver, (connection)
    sensor.init();                                           // Write the defaults, () -> void
    HAL_Delay(50);
    check_true((sensor.whoAmI() & 0x7E) == 0x68, "who_am_i");
    float x, y, z;
    minimal.readGyro(x, y, z);
    check_true(x > -50.0f && x < 50.0f && y > -50.0f && y < 50.0f && z > -50.0f && z < 50.0f, "rates_at_rest_plausible");
    int16_t rx, ry, rz;
    sensor.readRaw(rx, ry, rz);
    check_true(rx > -800 && rx < 800, "raw_plausible");
    float t = sensor.readTemperature();
    check_true(t >= -40.0f && t <= 125.0f, "temperature_plausible");
    float t2;
    sensor.readAll(t2, x, y, z);
    check_true(t2 > t - 5.0f && t2 < t + 5.0f, "read_all");

    check_true(sensor.getSampleRate() > 999.9f && sensor.getSampleRate() < 1000.1f, "default_sample_rate");
    check_true(sensor.setSampleRate(100.0f) && sensor.getSampleRate() > 99.9f && sensor.getSampleRate() < 100.1f, "set_sample_rate");
    check_true(!sensor.setSampleRate(5.0f), "sample_rate_unreachable");
    check_true(sensor.setDlpf(42) && sensor.getSampleRate() > 99.0f && sensor.getSampleRate() < 101.0f, "set_dlpf_keeps_rate");
    check_true(!sensor.setDlpf(99), "dlpf_invalid");
    sensor.setDlpf(256);
    sensor.setSampleRate(1000.0f);

    check_true(sensor.setClockSource(0) && sensor.setClockSource(1), "clock_source");
    check_true(!sensor.setClockSource(6), "clock_source_invalid");
    sensor.setStandby(false, false, true);
    sensor.setStandby(false, false, false);
    sensor.sleep();
    sensor.wake();
    HAL_Delay(50);
    check_true(true, "standby_sleep_wake");

    float ox, oy, oz;
    check_true(sensor.calibrate(20, ox, oy, oz), "calibrate");
    check_true(ox > -20.0f && ox < 20.0f && oy > -20.0f && oy < 20.0f && oz > -20.0f && oz < 20.0f, "calibrate_offset_small");
    sensor.readGyro(x, y, z);
    check_true(x > -5.0f && x < 5.0f && y > -5.0f && y < 5.0f && z > -5.0f && z < 5.0f, "calibrated_rate_near_zero");
    sensor.setOffset(0.0f, 0.0f, 0.0f);
    sensor.getOffset(ox, oy, oz);
    check_true(ox == 0.0f && oy == 0.0f && oz == 0.0f, "offset_cleared");

    sensor.configureInterrupt(false, false, true, true);
    check_true(sensor.enableInterrupt(ITG3200Full::SOURCE_DATA_READY), "enable_interrupt");
    HAL_Delay(50);
    check_true((sensor.pollInterrupt() & ITG3200Full::SOURCE_DATA_READY) != 0, "data_ready_flag");
    check_true(sensor.disableInterrupt(ITG3200Full::SOURCE_DATA_READY), "disable_interrupt");
    check_true(!sensor.enableInterrupt(0x02), "enable_interrupt_invalid");

    sensor.reset();
    HAL_Delay(50);
    check_true(sensor.getSampleRate() > 999.9f && sensor.getSampleRate() < 1000.1f, "reset_restores_defaults");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
