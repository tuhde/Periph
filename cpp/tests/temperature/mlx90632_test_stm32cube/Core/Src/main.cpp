#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Mlx90632.h"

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

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();

    I2CConnectionSTM32Cube connection(&hi2c1, Mlx90632Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

    Mlx90632Minimal minimal(connection);
    check_true(minimal.init(), "minimal_init");
    float obj = 0, amb = 0;
    check_true(minimal.read(obj, amb) && amb > -20.0f && amb < 85.0f && obj > -40.0f && obj < 200.0f, "minimal_read");

    Mlx90632Full sensor(connection);
    check_true(sensor.init(), "full_init");
    uint16_t status = sensor.readRegister(0x3FFF);
    check_true((status & 0x0100) != 0, "brown_out_set");
    check_true((status & 0x0200) == 0, "eeprom_idle");
    uint16_t code = sensor.productCode();
    check_true(code != 0 && code != 0xFFFF, "product_code");
    uint16_t id[3] = {0, 0, 0};
    check_true(sensor.chipId(id) && (id[0] | id[1] | id[2]) != 0, "chip_id");
    float o = sensor.readObject();
    check_true(o > -40.0f && o < 200.0f, "read_object");
    float a = sensor.readAmbient();
    check_true(a > -20.0f && a < 85.0f, "read_ambient");
    int16_t raw[9];
    check_true(sensor.readRaw(raw) == 6, "read_raw");
    uint8_t pos = sensor.cyclePosition();
    check_true(pos == 1 || pos == 2, "cycle_position");
    sensor.clearNewData();
    check_true(!sensor.newData(), "new_data_cleared");
    HAL_Delay(2500);
    check_true(sensor.newData(), "new_data_set");

    check_true(sensor.setEmissivity(0.95f) && sensor.getEmissivity() > 0.949f && sensor.getEmissivity() < 0.951f, "emissivity_set");
    sensor.setEmissivity(1.0f);
    check_true(!sensor.setEmissivity(0.0f), "emissivity_range");

    sensor.setMode(Mlx90632Mode::STEP);
    check_true((sensor.readRegister(0x3001) & 0x0006) == 0x0004, "mode_step");
    check_true(sensor.measureOnce(o, a) && o > -40.0f && o < 200.0f && a > -20.0f && a < 85.0f, "measure_once");
    sensor.setMode(Mlx90632Mode::CONTINUOUS);
    uint16_t control = sensor.readRegister(0x3001);
    check_true((control & 0x0006) == 0x0006, "mode_continuous");

    float rate = sensor.getRefreshRate();
    check_true(rate >= 0.5f && rate <= 64.0f, "refresh_rate");
    check_true(!sensor.setRefreshRate(2.0f) && sensor.lastError() == Mlx90632Minimal::Error::EEPROM_GUARD, "refresh_rate_guard");
    check_true(!sensor.writeRegister(0x24D5, 0) && sensor.lastError() == Mlx90632Minimal::Error::PROTECTED, "write_register_eeprom");
    check_true(sensor.writeRegister(0x3001, control), "write_register");

    check_true(sensor.softReset(), "soft_reset");
    check_true((sensor.readRegister(0x3FFF) & 0x0100) != 0, "soft_reset_brown_out");
    a = sensor.readAmbient();
    check_true(a > -20.0f && a < 85.0f, "after_reset");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
