#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "AK8975.h"

static UART_HandleTypeDef huart2;
static I2C_HandleTypeDef hi2c1;

// SysTick_Handler overrides the weak default in startup_stm32f411xe.s —
// without this, HAL_GetTick()/HAL_Delay() never advance.
static void onField(float x, float y, float z) {
    printf("DRDY  %.1f %.1f %.1f uT\r\n", x, y, z);
}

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

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, AK8975Minimal::ADDRESS);

    AK8975Full sensor(connection);                           // Create AK8975 driver, (connection)
    // Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
    sensor.init();                                           // Check WIA, read the fuse-ROM sensitivity, () → bool
    // The chip stays in power-down; every read starts a single measurement.

    uint8_t id = 0, info = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool
    sensor.info(info);                                       // AKM device information, (info&) → bool
    printf("WIA 0x%02x  INFO 0x%02x\r\n", id, info);
    uint8_t asax, asay, asaz;
    sensor.read_sensitivity(asax, asay, asaz);               // Fuse-ROM sensitivity values, (asax&, asay&, asaz&) → void
    printf("ASA %u %u %u\r\n", asax, asay, asaz);

    float x, y, z;
    sensor.read_field(x, y, z);                              // Measure magnetic field, (x&, y&, z&) → bool µT
    // Single measurement (CNTL = 0x01), waits for DRDY (≤ 9 ms); false on HOFL / DERR / timeout.
    printf("%.1f %.1f %.1f uT\r\n", x, y, z);
    int16_t rx, ry, rz;
    sensor.read_raw(rx, ry, rz);                             // Raw counts, (x&, y&, z&) → bool
    // Signed counts without the sensitivity adjustment.
    printf("raw %d %d %d\r\n", rx, ry, rz);
    bool drdy, hofl, derr;
    sensor.read_status(drdy, hofl, derr);                    // Status flags, (drdy&, hofl&, derr&) → bool
    // Reading ST2 clears DRDY.
    printf("DRDY %d HOFL %d DERR %d\r\n", drdy, hofl, derr);
    float heading = 0;
    sensor.heading(heading, 2.5f);                           // Compass heading, (heading&, declinationDeg = 0) → bool degrees 0–360
    // Board flat: atan2(y, x) plus the declination.
    printf("heading %.1f\r\n", heading);
    bool passed = false;
    sensor.self_test(passed, x, y, z);                       // Self-test, (passed&, x&, y&, z&) → bool
    // Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
    printf("self-test %s\r\n", passed ? "passed" : "failed");
    sensor.set_offset(1.0f, -2.0f, 0.5f);                    // Hard-iron offset, (x, y, z µT) → void
    sensor.get_offset(x, y, z);                              // Hard-iron offset, (x&, y&, z&) → void
    sensor.set_offset(0.0f, 0.0f, 0.0f);
    sensor.calibrate(5.0f, x, y, z);                         // Min/max calibration, (seconds, x&, y&, z&) → bool
    // Rotate the board while it runs; the offset is stored and subtracted by read_field.
    printf("offset %.1f %.1f %.1f uT\r\n", x, y, z);
    printf("DRDY %d\r\n", sensor.poll_interrupt());              // DRDY flag, () → bool
    sensor.on_interrupt(onField);                            // Subscribe to DRDY, (callback(x, y, z), intPin = nullptr) → void
    // Rising edge on the DRDY pin (connection.intPin()); without a pin use poll_interrupt().
    HAL_Delay(1000);
    sensor.off_interrupt();                                  // Unsubscribe, () → void
    sensor.power_down();                                     // Power-down mode, () → bool
    // sensor.disable_i2c(true);                             // Disable I²C until power cycle, (confirm) → bool
    // Irreversible without a power cycle.
    while (true) HAL_Delay(1000);
}
