#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Tsl2591.h"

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

static int passed = 0, failed = 0;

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

    I2CConnectionSTM32Cube connection(&hi2c1, Tsl2591Minimal::I2C_ADDRESS);

    Tsl2591Minimal sensor(connection);                     // Create TSL2591 driver, (connection)
    check_true(sensor.init(), "init");                     // Check ID, medium gain, 100 ms, () → bool
    float lx = sensor.read();                              // Read illuminance, () → float lux
    check_true((lx >= 0.0f && lx <= 100000.0f) || sensor.lastError() == Tsl2591Minimal::ERR_SATURATED, "read_lux_in_range");

    Tsl2591Full full(connection);                          // Create TSL2591 Full driver, (connection)
    full.init();
    check_true(full.deviceId() == 0x50, "device_id");      // Read the ID register, () → int
    check_true(full.dataValid(), "data_valid");            // Integration complete, () → bool
    uint16_t ch0 = 0, ch1 = 0;
    check_true(full.readRaw(ch0, ch1), "read_raw");        // Read both channels, (ch0&, ch1&) → bool
    full.setGain(Tsl2591Minimal::GAIN_LOW);                // Set ADC gain, (gain) → bool
    full.setIntegrationTime(Tsl2591Minimal::ATIME_200MS);  // Set integration time, (atime 0–5) → bool
    check_true(full.getGain() == Tsl2591Minimal::GAIN_LOW && full.getIntegrationTime() == Tsl2591Minimal::ATIME_200MS,
               "gain_integration_roundtrip");
    check_true(fabsf(full.integrationTime() - 0.2f) < 1e-4f, "integration_time_s");  // Integration time, () → float s
    full.setIntegrationTime(Tsl2591Minimal::ATIME_100MS);
    int gain = full.autoGain();                            // Auto-gain, (minCount=100, maxCount=30000) → int
    check_true(gain >= 0 && gain <= Tsl2591Minimal::GAIN_MAX, "auto_gain_valid");
    full.setThresholds(0, 65535);                          // Set persist window, (low, high, noPersist=false) → bool
    full.setThresholds(0, 65535, true);                    // Set no-persist window, (low, high, noPersist=true) → bool
    check_true(full.setPersistence(3), "set_persistence"); // Persist filter, (cycles 0–60) → bool
    full.forceInterrupt();                                 // Force an interrupt, () → bool
    check_true(full.status().aint, "force_interrupt_status");  // Decoded status, () → Status
    full.clearInterrupt(false, true);                      // Clear interrupts, (noPersist=false, both=false) → bool
    Tsl2591Full::Status st = full.status();
    check_true(!st.aint && !st.npintr, "clear_interrupt_status");
    check_true(full.pollInterrupt() == 0, "poll_interrupt_none");  // Pending sources, () → uint8_t
    full.disable();                                        // Power down, () → bool
    full.enable();                                         // Power up, () → bool
    check_true(full.readRaw(ch0, ch1), "enable_reads");
    check_true(full.reset() && full.getGain() == Tsl2591Minimal::GAIN_MEDIUM, "reset_defaults");  // Reset the chip, () → bool

    printf("===DONE: %d passed, %d failed===\r\n", passed, failed);
    while (true) HAL_Delay(1000);
}
