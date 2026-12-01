#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Veml6075.h"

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

static void show(const char* label, long value) {
    printf("%s %ld\r\n", label, value);
}
static void showf(const char* label, float value) {
    printf("%s %.4f\r\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    HAL_Delay(ms);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Veml6075Minimal::I2C_ADDRESS);
    Veml6075Full sensor(connection);                    // Create VEML6075 Full driver, (connection)
    bool ok = sensor.init();                            // Check ID 0x0026, 100 ms, continuous, power on, () → bool
    // ERR_ID if the ID is not 0x0026, ERR_BUS on a NACK; lastError() tells which
    show("init", ok);
    show("error", sensor.lastError());                  // Error of the last operation, () → int
    show("id", sensor.deviceId());                      // Read the ID register, () → uint16_t
    // low byte 0x26 for the VEML6075; 0 on a bus error
    Veml6075Reading reading;
    sensor.read(reading);                               // Read UV, (out) → bool {uva, uvb, uvIndex}
    // raw counts and the compensated UV index
    show("uva", reading.uva);
    show("uvb", reading.uvb);
    showf("uv_index", reading.uvIndex);
    show("uva_raw", sensor.readUva());                  // Read raw UVA, () → uint16_t counts
    // UVA_DATA, 0–65535
    show("uvb_raw", sensor.readUvb());                  // Read raw UVB, () → uint16_t counts
    // UVB_DATA, 0–65535
    uint16_t uvcomp1 = 0, uvcomp2 = 0;
    sensor.readComp(uvcomp1, uvcomp2);                  // Read compensation, (uvcomp1, uvcomp2) → bool
    // visible and infrared response
    show("uvcomp1", uvcomp1);
    show("uvcomp2", uvcomp2);
    Veml6075Channels channels;
    sensor.readAll(channels);                           // Read all channels, (out) → bool {uva, uvb, uvcomp1, uvcomp2}
    // the four raw counts
    show("all_uva", channels.uva);
    showf("uv_index", sensor.readUvIndex());            // Read UV index, () → float
    // visible/IR contribution subtracted
    showf("uva_w_m2", sensor.readUvaIrradiance());      // Read UVA irradiance, () → float W/m²
    // 0.93 counts per µW/cm² at 50 ms, uncompensated
    showf("uvb_w_m2", sensor.readUvbIrradiance());      // Read UVB irradiance, () → float W/m²
    // 2.1 counts per µW/cm² at 50 ms, uncompensated

    sensor.setIntegrationTime(200);                     // Integration time, (milliseconds 50/100/200/400/800) → bool
    // longer = more counts per µW/cm²; ERR_ARG for other values
    show("integration_ms", sensor.getIntegrationTime());  // Integration time, () → uint16_t ms
    // read back from UV_CONF
    sensor.setHighDynamic(true);                        // Dynamic setting, (on) → bool
    // HD = 1 extends the range
    sensor.setHighDynamic(false);                       // Dynamic setting, (on) → bool
    // back to the normal dynamic setting
    waitMs(250);

    sensor.shutdown();                                  // Shut down, () → bool
    // SD = 1, 0.8 µA, last results kept
    sensor.powerOn();                                   // Power on, () → bool
    // SD = 0; wait one integration time
    waitMs(250);

    sensor.setActiveForce(true);                        // Active-force mode, (on) → bool
    // measure only on trigger
    sensor.trigger(channels);                           // Trigger, (out) → bool {uva, uvb, uvcomp1, uvcomp2}
    // one measurement, waits one integration time
    show("triggered_uva", channels.uva);
    sensor.setActiveForce(false);                       // Active-force mode, (on) → bool
    // back to continuous measurement

    sensor.setCompensationCoefficients(2.22f, 1.33f, 2.95f, 1.74f, 0.001461f, 0.002591f);
    // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → void
    // defaults for the open-air sensor at 100 ms
    while (1) {}
}
