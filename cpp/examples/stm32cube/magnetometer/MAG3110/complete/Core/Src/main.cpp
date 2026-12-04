#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "MAG3110.h"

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

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, MAG3110Minimal::ADDRESS);

    MAG3110Full sensor(connection);                          // Create MAG3110 driver, (connection)
    // The FXMS3110CD variant answers at 0x0F; the same driver works there.
    sensor.init();                                           // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool
    // Defaults: CTRL_REG1 = 0x01 (ACTIVE, 80 Hz, OSR 16), CTRL_REG2 = 0x80 (AUTO_MRST_EN).

    uint8_t id = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0xC4)
    printf("WHO_AM_I 0x%02x\r\n", id);

    float x, y, z;
    sensor.read_field(x, y, z);                              // Read magnetic field, (x&, y&, z&) → bool µT
    // Waits for ZYXDR, then burst-reads OUT_X_MSB … OUT_Z_LSB; 0.10 µT/LSB.
    printf("%.1f %.1f %.1f uT\r\n", x, y, z);
    int16_t rx, ry, rz;
    sensor.read_raw(rx, ry, rz);                             // Raw counts, (x&, y&, z&) → bool
    // Signed 16-bit counts; ±10000 counts = ±1000 µT.
    printf("raw %d %d %d\r\n", rx, ry, rz);
    float heading = 0;
    sensor.heading(heading);                                 // Compass heading, (heading&) → bool degrees 0–360
    // atan2(y, x); the board must be level (no tilt compensation).
    printf("heading %.1f\r\n", heading);
    float temp = 0;
    sensor.read_temperature(temp);                           // Die temperature, (celsius&) → bool
    // 1 °C/LSB with an untrimmed offset.
    printf("die %.0f C\r\n", temp);
    uint8_t status = 0;
    sensor.read_status(status);                              // DR_STATUS, (status&) → bool
    printf("DR_STATUS 0x%02x ZYXDR %d\r\n", status, sensor.poll_interrupt());   // ZYXDR flag, () → bool
    sensor.set_rate(10.0f, 32);                              // Data rate, (odrHz, oversampling = 16: 16/32/64/128) → bool
    // Nearest ODR = 80 / 2^(DR + OS) Hz; the chip passes through STANDBY.
    float odr = 0;
    uint8_t osr = 0;
    sensor.get_rate(odr, osr);                               // Data rate, (odrHz&, oversampling&) → bool
    printf("%.2f Hz OSR %d\r\n", odr, osr);
    sensor.set_rate(80.0f, 16);
    sensor.set_fast_read(true);                              // Fast read, (on) → bool
    // Only the MSB registers are read: 256 counts (25.6 µT) resolution.
    sensor.read_raw(rx, ry, rz);
    sensor.set_fast_read(false);
    sensor.set_offsets(100, -200, 50);                       // User offsets, (x, y, z counts ±10000) → bool
    int16_t ox, oy, oz;
    sensor.get_offsets(ox, oy, oz);                          // User offsets, (x&, y&, z&) → bool counts
    printf("offsets %d %d %d\r\n", ox, oy, oz);
    sensor.set_offsets(0, 0, 0);
    sensor.set_raw_mode(true);                               // Raw mode, (raw) → bool
    // RAW = 1 ignores the user offsets (the factory calibration stays applied).
    sensor.set_raw_mode(false);
    sensor.calibrate_offsets(200, ox, oy, oz);               // Hard-iron calibration, (samples, x&, y&, z&) → bool counts
    // Rotate the board while it samples; (max + min) / 2 is stored in the offset registers.
    printf("calibrated %d %d %d\r\n", ox, oy, oz);
    sensor.standby();                                        // STANDBY, () → bool
    sensor.trigger(x, y, z);                                 // Triggered measurement, (x&, y&, z&) → bool µT
    // One measurement from STANDBY (TM = 1); the chip returns to STANDBY.
    sensor.active();                                         // ACTIVE, () → bool
    sensor.sensor_reset();                                   // Magnetic sensor reset, () → bool
    // Mag_RST: restores the sensor after a field above full scale; waits until it self-clears.
    sensor.on_interrupt([](float ix, float iy, float iz) {   // Data-ready callback, (callback, intPin = nullptr) → void
        printf("INT1 %.1f %.1f %.1f\r\n", ix, iy, iz);
    });
    // Needs an InputPin on INT1 (argument or connection.intPin()); otherwise poll poll_interrupt().
    sensor.off_interrupt();                                  // Stop callbacks, () → void
    while (true) HAL_Delay(1000);
}
