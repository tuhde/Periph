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
static void showText(const char* label, const char* value) {
    printf("%s %s\r\n", label, value);
}
static const char* riskBand(float uvIndex) {
    if (uvIndex < 3.0f) return "low";
    if (uvIndex < 6.0f) return "moderate";
    if (uvIndex < 8.0f) return "high";
    if (uvIndex < 11.0f) return "very high";
    return "extreme";
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Veml6075Minimal::I2C_ADDRESS);
    Veml6075Full sensor(connection);                    // Create VEML6075 Full driver, (connection)
    sensor.init();                                      // Check ID 0x0026, 100 ms, continuous, power on, () → bool
    show("id", sensor.deviceId());                      // Read the ID register, () → uint16_t
    show("integration_ms", sensor.getIntegrationTime());  // Integration time, () → uint16_t ms

    // --- UV-index monitor ---
    // Take the sensor outside or hold it under a UV lamp: UVA and UVB rise
    // with the UV light, the compensation channels follow visible and
    // infrared light and are subtracted before the UV index is computed.
    Veml6075Reading reading;
    uint16_t uvcomp1 = 0, uvcomp2 = 0;
    for (int i = 0; i < 20; i++) {
        sensor.read(reading);                           // Read UV, (out) → bool {uva, uvb, uvIndex}
        sensor.readComp(uvcomp1, uvcomp2);              // Read compensation, (uvcomp1, uvcomp2) → bool
        show("uva", reading.uva);
        show("uvb", reading.uvb);
        show("uvcomp1", uvcomp1);
        show("uvcomp2", uvcomp2);
        showf("uv_index", reading.uvIndex);
        showText("risk", riskBand(reading.uvIndex));
        waitMs(1000);
    }

    // --- Integration times ---
    // The counts scale with the integration time; the UV index stays the
    // same because the driver scales the responses with it.
    static const uint16_t times[5] = { 50, 100, 200, 400, 800 };
    Veml6075Channels channels;
    for (int i = 0; i < 5; i++) {
        sensor.setIntegrationTime(times[i]);            // Integration time, (milliseconds) → bool
        waitMs(times[i] + times[i] / 5);
        sensor.readAll(channels);                       // Read all channels, (out) → bool
        show("integration_ms", times[i]);
        show("uva", channels.uva);
        show("uvb", channels.uvb);
        showf("uv_index", sensor.readUvIndex());        // Read UV index, () → float
    }
    sensor.setIntegrationTime(100);

    // --- Dynamic setting ---
    // The high dynamic setting extends the range for bright sunlight.
    sensor.setHighDynamic(true);                        // Dynamic setting, (on) → bool
    waitMs(150);
    show("hd_uva", sensor.readUva());                   // Read raw UVA, () → uint16_t counts
    show("hd_uvb", sensor.readUvb());                   // Read raw UVB, () → uint16_t counts
    sensor.setHighDynamic(false);
    waitMs(150);
    show("normal_uva", sensor.readUva());
    show("normal_uvb", sensor.readUvb());

    // --- Shutdown and wake-up ---
    // In shutdown the sensor draws 0.8 µA and keeps the last results.
    sensor.shutdown();                                  // Shut down, () → bool
    show("shutdown_last_uva", sensor.readUva());
    waitMs(1000);
    sensor.powerOn();                                   // Power on, () → bool
    waitMs(150);
    show("awake_uva", sensor.readUva());

    // --- Active force ---
    // In active-force mode the sensor measures only when triggered, which
    // saves power between readings.
    sensor.setActiveForce(true);                        // Active-force mode, (on) → bool
    for (int i = 0; i < 3; i++) {
        sensor.trigger(channels);                       // Trigger, (out) → bool {uva, uvb, uvcomp1, uvcomp2}
        show("triggered_uva", channels.uva);
        show("triggered_uvb", channels.uvb);
        waitMs(1000);
    }
    sensor.setActiveForce(false);                       // Active-force mode, (on) → bool
    waitMs(150);

    // --- Irradiance ---
    showf("uva_w_m2", sensor.readUvaIrradiance());      // Read UVA irradiance, () → float W/m²
    showf("uvb_w_m2", sensor.readUvbIrradiance());      // Read UVB irradiance, () → float W/m²

    // --- Coefficients ---
    // A cover glass changes the coefficients; calibrate against a reference
    // meter and set your own.
    showf("default_uv_index", sensor.readUvIndex());
    sensor.setCompensationCoefficients(2.0f, 1.2f, 2.7f, 1.6f, 0.0016f, 0.0028f);  // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → void
    showf("custom_uv_index", sensor.readUvIndex());
    while (1) {}
}
