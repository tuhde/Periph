#include <stdio.h>
#include <math.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Veml6070.h"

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

static void onAck(uint8_t status) {
    printf("ACK callback %u\r\n", (unsigned)status);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, 0x38);
    I2CConnectionSTM32Cube connectionMsb(&hi2c1, 0x39);
    I2CConnectionSTM32Cube ara(&hi2c1, 0x18);
    VEML6070Full sensor(connection, connectionMsb, &ara);           // Create VEML6070 driver, (connection, connectionMsb, araConnection=nullptr) → void
                                                                    // araConnection is only needed by pollInterrupt()
    sensor.init();                                                  // Clear ACK, start at 1T, () → bool
                                                                    // writes command 0x06

    printf("refresh time %.3f s\r\n", (double)sensor.refreshTime(300.0f));  // Refresh time, (rsetKohm=300) → float s
                                                                    // RSET / 2.4 ms x IT factor
    HAL_Delay(200);
    uint16_t steps = 0;
    sensor.readUva(steps);                                          // Read UVA, (steps&) → bool
                                                                    // MSB from 0x39, then LSB from 0x38
    printf("UVA %u steps\r\n", (unsigned)steps);
    float irradiance = 0;
    sensor.readIrradiance(irradiance, 300.0f);                      // Read irradiance, (irradiance&, rsetKohm=300) → bool
                                                                    // W/m², 0.05 W/m² per step at 100 ms refresh
    printf("irradiance %.3f W/m2\r\n", (double)irradiance);

    sensor.setIntegrationTime(2.0f);                                // Set integration time, (factor 0.5|1|2|4) → bool
    printf("integration time %.1f T\r\n", (double)sensor.getIntegrationTime());  // Get integration time, () → float
                                                                    // from the shadow command (no read-back)
    printf("command 0x%02X\r\n", (unsigned)sensor.command());       // Last command byte, () → uint8_t
                                                                    // 0x0A at 2T

    sensor.shutdown();                                              // Enter shutdown, () → bool
                                                                    // 1 µA, SD = 1
    sensor.wake();                                                  // Leave shutdown, () → bool
                                                                    // wait one refresh time before reading

    sensor.setAck(true, 145);                                       // Configure ACK, (enabled, thresholdSteps=102) → bool
                                                                    // threshold 102 or 145 steps
    sensor.setAck(false);

    bool subscribed = sensor.onInterrupt(onAck);                    // Subscribe, (callback, intPin=nullptr) → bool
                                                                    // false without an INT pin wired to ACK
    printf("subscribed %d\r\n", (int)subscribed);
    sensor.enableInterrupt(102);                                    // Enable ACK, (thresholdSteps=102) → bool
    printf("ARA %d\r\n", sensor.pollInterrupt());                   // Read the ARA, () → int
                                                                    // 1 if the sensor was alerting (releases ACK), -1 without ARA connection
    sensor.disableInterrupt();                                      // Disable ACK, () → bool
    sensor.offInterrupt();                                          // Unsubscribe, () → void
    while (1) {}
}
