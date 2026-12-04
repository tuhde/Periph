#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include <math.h>
#include "Mlx90640.h"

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
    hi2c1.Init.ClockSpeed      = 400000;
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

// True when every valid pixel lies in the sensor range (-40...300 C).
static bool plausible(const float* v) {
    for (int p = 0; p < 768; p++) if (v[p] == v[p] && (v[p] < -40.0f || v[p] > 300.0f)) return false;
    return true;
}

// Number of valid (non-NaN) pixels.
static int validCount(const float* v) {
    int n = 0;
    for (int p = 0; p < 768; p++) if (v[p] == v[p]) n++;
    return n;
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();

    I2CConnectionSTM32Cube connection(&hi2c1, Mlx90640Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

    static Mlx90640Minimal minimal(connection);
    check_true(minimal.init(), "minimal_init");
    static float frame[768];
    check_true(minimal.readFrame(frame) && plausible(frame) && validCount(frame) >= 760, "minimal_frame");
    float amb = minimal.readAmbient();
    check_true(amb > -40.0f && amb < 85.0f, "minimal_ambient");

    static Mlx90640Full sensor(connection);
    check_true(sensor.init(), "full_init");
    uint16_t control = sensor.readRegister(0x800D);
    check_true((control & 0x1000) != 0, "control_chess");
    int sp1 = sensor.readSubpage(frame);
    int n = validCount(frame);
    int sp2 = sensor.readSubpage(frame);
    check_true(sp1 >= 0 && sp2 >= 0 && sp1 != sp2, "subpages_alternate");
    check_true(n >= 380 && n <= 384, "subpage_half_valid");
    float px = sensor.readPixel(12, 16);
    check_true(px > -40.0f && px < 300.0f, "read_pixel");
    check_true(isnan(sensor.readPixel(0, 32)) && sensor.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "read_pixel_range");
    static int16_t raw[832];
    check_true(sensor.readRaw(raw) && raw[778] != 0, "read_raw");

    sensor.clearDataReady();
    check_true(!sensor.dataReady(), "data_ready_cleared");
    HAL_Delay(1200);
    check_true(sensor.dataReady(), "data_ready_set");

    sensor.setRefreshRate(4.0f);
    check_true(sensor.getRefreshRate() == 4.0f, "refresh_rate");
    check_true(!sensor.setRefreshRate(3.0f) && sensor.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "refresh_rate_invalid");
    sensor.setResolution(19);
    check_true(sensor.getResolution() == 19, "resolution");
    check_true(sensor.readFrame(frame) && plausible(frame), "frame_19bit");
    sensor.setResolution(18);
    sensor.setSubpageMode(Mlx90640SubpageMode::SUBPAGE1);
    check_true((sensor.readRegister(0x800D) & 0x0079) == 0x0019, "subpage_mode_reg");
    sensor.clearDataReady();
    HAL_Delay(600);
    sp1 = sensor.readSubpage(frame);
    sp2 = sensor.readSubpage(frame);
    check_true(sp1 == 1 && sp2 == 1, "subpage_repeat");
    sensor.setSubpageMode(Mlx90640SubpageMode::ALTERNATE);
    sensor.setChessMode(false);
    check_true((sensor.readRegister(0x800D) & 0x1000) == 0, "interleaved");
    sensor.setChessMode(true);

    check_true(sensor.setEmissivity(0.95f) && sensor.getEmissivity() > 0.949f && sensor.getEmissivity() < 0.951f, "emissivity_set");
    check_true(!sensor.setEmissivity(0.0f), "emissivity_range");
    sensor.setEmissivity(1.0f);
    sensor.setReflectedTemperature(20.0f);
    check_true(sensor.readFrame(frame) && plausible(frame), "reflected_frame");
    sensor.setReflectedTemperature(NAN);

    uint16_t bad[16];
    check_true(sensor.badPixels(bad, 16) <= 8, "bad_pixels_few");
    sensor.correctBadPixels(true);
    check_true(sensor.readFrame(frame) && validCount(frame) == 768, "corrected_frame_valid");
    sensor.correctBadPixels(false);

    check_true(!sensor.setI2cAddress(0x34) && sensor.lastError() == Mlx90640Minimal::Error::EEPROM_GUARD, "i2c_address_guard");
    check_true(!sensor.writeRegister(0x240C, 0x1901) && sensor.lastError() == Mlx90640Minimal::Error::PROTECTED, "write_register_eeprom");
    check_true(sensor.writeRegister(0x800D, control) && sensor.readRegister(0x800D) == control, "write_register");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
