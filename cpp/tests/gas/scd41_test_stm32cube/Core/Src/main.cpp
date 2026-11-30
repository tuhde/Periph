#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Scd41.h"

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
#define CHECK(c, l) check_true((c), (l))
#define NEAR(v, lo, hi, l) check_true(((v) >= (lo) && (v) <= (hi)), (l))
#define TEST_DELAY_MS(ms) HAL_Delay(ms)



int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x62);
    SCD41Full sensor(connection);

    CHECK(sensor.init(), "init");                          // Stop, read serial, start periodic, () → bool
    uint64_t serial = 0;
    CHECK(sensor.serial_number(serial) && serial != 0 && serial < (1ull << 48), "serial_number");
    SCD41Measurement m;
    CHECK(sensor.read(m), "read");
    NEAR(m.co2_ppm, 0.0f, 40000.0f, "read_co2");
    NEAR(m.temperature_c, -20.0f, 60.0f, "read_temperature");
    NEAR(m.humidity_rh, 0.0f, 100.0f, "read_humidity");
    NEAR(sensor.read_co2(), 0.0f, 40000.0f, "read_co2_single");
    NEAR(sensor.read_temperature(), -20.0f, 60.0f, "read_temperature_single");
    NEAR(sensor.read_humidity(), 0.0f, 100.0f, "read_humidity_single");
    bool ready = false;
    CHECK(sensor.data_ready(ready), "data_ready");
    for (int i = 0; i < 60 && sensor.data_ready(ready) && !ready; i++) TEST_DELAY_MS(100);
    CHECK(sensor.read_measurement(m), "read_measurement");
    float offset = sensor.get_temperature_offset();
    CHECK(sensor.set_temperature_offset(5.4f) && sensor.get_temperature_offset() > 5.39f
          && sensor.get_temperature_offset() < 5.41f, "temperature_offset");
    if (offset >= 0.0f) sensor.set_temperature_offset(offset);
    int32_t altitude = sensor.get_altitude();
    CHECK(sensor.set_altitude(321) && sensor.get_altitude() == 321, "altitude");
    if (altitude >= 0) sensor.set_altitude((uint16_t)altitude);
    CHECK(sensor.set_ambient_pressure(101300) && sensor.read(m), "ambient_pressure_read");
    bool asc = false, asc2 = false;
    sensor.get_auto_calibration(asc);
    CHECK(sensor.set_auto_calibration(!asc) && sensor.get_auto_calibration(asc2) && asc2 == !asc, "auto_calibration");
    sensor.set_auto_calibration(asc);
    CHECK(sensor.read_word(0xE4B8) >= 0, "read_word");
    CHECK(sensor.write_word(0xE000, 1013) && sensor.read(m), "write_word");
    CHECK(sensor.stop_periodic() && sensor.start_low_power_periodic() && sensor.read(m), "low_power_read");
    sensor.stop_periodic();
    sensor.measure_single_shot(m);  // discard the first single shot after idle
    CHECK(sensor.measure_single_shot(m) && m.co2_ppm >= 0.0f && m.co2_ppm <= 40000.0f && m.temperature_c >= -20.0f && m.temperature_c <= 60.0f, "single_shot");
    float shotT = 0.0f, shotRh = 0.0f;
    CHECK(sensor.measure_single_shot_rht_only(shotT, shotRh) && shotT >= -20.0f && shotT <= 60.0f && shotRh >= 0.0f && shotRh <= 100.0f, "single_shot_rht_only");
    CHECK(sensor.start_periodic(), "start_periodic");
    bool ok = false;
    CHECK(sensor.self_test(ok) && ok, "self_test");
    CHECK(sensor.reinit() && sensor.read(m), "reinit_read");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
