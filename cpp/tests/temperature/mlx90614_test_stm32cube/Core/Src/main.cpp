#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "MLX90614.h"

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

    I2CConnectionSTM32Cube connection(&hi2c1, MLX90614Minimal::I2C_ADDRESS);

    // SMBus part: bus at 100 kHz or less. Sleep is not exercised (no wake pin).
    MLX90614Minimal minimal(connection);
    minimal.init();
    MLX90614Full sensor(connection);                         // Create MLX90614 driver, (connection)
    sensor.init();                                           // No bus access, () → void
    HAL_Delay(300);
    float obj = minimal.readObjectTemperature();
    check_true(obj >= -70.0f && obj <= 380.0f, "object_plausible");
    float amb = sensor.readAmbientTemperature();
    check_true(amb >= -40.0f && amb <= 125.0f, "ambient_plausible");
    float d = sensor.readRam(0x06) * 0.02f - 273.15f - amb;
    check_true(d < 1.0f && d > -1.0f, "ram_matches_ambient");
    sensor.readRawIr(1);
    check_true(sensor.lastError() == MLX90614Minimal::Error::OK, "raw_ir_read");
    uint16_t flags = sensor.readFlags();
    check_true((flags & MLX90614Full::FLAG_INIT) != 0, "flags_init");
    check_true((flags & MLX90614Full::FLAG_EEBUSY) == 0, "flags_not_busy");
    check_true(sensor.getAddress() == MLX90614Minimal::I2C_ADDRESS, "address_matches");
    check_true(sensor.readId() != 0, "id_nonzero");
    uint16_t config = sensor.getConfig();
    check_true(config == sensor.readEeprom(0x05), "config_matches_eeprom");
    check_true(((config >> 8) & 7) >= 4, "fir_code_valid");
    if (config & 0x40) {
        float t2 = sensor.readObject2Temperature();
        check_true(t2 >= -70.0f && t2 <= 380.0f, "object2_plausible");
    } else {
        sensor.readObject2Temperature();
        check_true(sensor.lastError() == MLX90614Minimal::Error::SINGLE_ZONE, "object2_single_zone");
    }
    float lo = 0, hi = 0;
    check_true(sensor.getRange(lo, hi) && lo <= hi, "range_ordered");

    float eps = sensor.getEmissivity();
    check_true(eps >= 0.1f && eps <= 1.0f, "emissivity_range");
    uint16_t word = sensor.readEeprom(0x04);
    check_true(sensor.writeEeprom(0x04, word) && sensor.readEeprom(0x04) == word, "emissivity_roundtrip");

    check_true(!sensor.writeEeprom(0x0F, 0) && sensor.lastError() == MLX90614Minimal::Error::PROTECTED, "write_eeprom_protected");
    check_true(!sensor.writeEeprom(0x1C, 0) && sensor.lastError() == MLX90614Minimal::Error::PROTECTED, "write_eeprom_id");
    sensor.readRawIr(3);
    check_true(sensor.lastError() == MLX90614Minimal::Error::INVALID_ARGUMENT, "raw_ir_channel");
    check_true(!sensor.wake() && sensor.lastError() == MLX90614Minimal::Error::NO_WAKE_PIN, "wake_without_pin");

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
