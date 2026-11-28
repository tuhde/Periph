#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "BQ32000.h"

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


// Converts "\n" to "\r\n" for the ST-LINK virtual COM port.
static void out(const char* fmt, ...) {
    char text[160];
    char line[320];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(text, sizeof(text), fmt, ap);
    va_end(ap);
    size_t j = 0;
    for (size_t i = 0; text[i] && j < sizeof(line) - 2; i++) {
        if (text[i] == '\n') line[j++] = '\r';
        line[j++] = text[i];
    }
    HAL_UART_Transmit(&huart2, reinterpret_cast<uint8_t*>(line), static_cast<uint16_t>(j), HAL_MAX_DELAY);
}

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { out("PASS %s\n", label); passed++; }
    else      { out("FAIL %s\n", label); failed++; }
}
#define CHECK(c, l) check_true((c), (l))

static void run_tests(BQ32000Full& rtc) {
    BQ32000Minimal::DateTime set = {2026, 11, 28, 6, 12, 0, 0};
    CHECK(rtc.setDatetime(set), "set_datetime");
    BQ32000Minimal::DateTime dt;
    rtc.getDatetime(dt);
    CHECK(dt.year == 2026 && dt.month == 11 && dt.day == 28 && dt.weekday == 6, "datetime_roundtrip_date");
    CHECK(dt.hour == 12 && dt.minute == 0 && dt.second <= 2, "datetime_roundtrip_time");
    CHECK(!rtc.oscillatorFailed(), "oscillator_fail_cleared_by_set_datetime");

    rtc.setCentury(true, 1);
    bool en = false;
    uint8_t cent = 0;
    rtc.getCentury(en, cent);
    CHECK(en && cent == 1, "century_roundtrip");
    rtc.getDatetime(dt);
    CHECK(dt.hour == 12, "century_keeps_hour");
    rtc.setCentury(false, 0);

    rtc.setCalibration(12.2f);
    CHECK(fabsf(rtc.getCalibration() - 12.207f) < 0.01f, "calibration_positive");
    rtc.setCalibration(-20.0f);
    CHECK(fabsf(rtc.getCalibration() + 20.345f) < 0.01f, "calibration_negative");
    rtc.setCalibration(0.0f);

    rtc.setIrq(false);
    CHECK((rtc.readRegister(0x07) & 0xC0) == 0x00, "irq_low");
    rtc.setIrq(true);
    CHECK((rtc.readRegister(0x07) & 0xC0) == 0x80, "irq_high");

    rtc.disableTrickleCharge();
    CHECK((rtc.readRegister(0x09) & 0x0F) == 0x0A && (rtc.readRegister(0x08) & 0x20) == 0, "trickle_disabled");
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, BQ32000Minimal::I2C_ADDRESS);
    BQ32000Full rtc(connection);
    run_tests(rtc);
    out("===DONE: %d passed, %d failed===\n", passed, failed);
    while (true) HAL_Delay(1000);
}
