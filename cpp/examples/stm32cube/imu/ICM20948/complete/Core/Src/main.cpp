#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "ICM20948.h"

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

    I2CConnectionSTM32Cube connection(&hi2c1, 0x68);
    ICM20948Full imu(connection);     // Create ICM20948 driver, (connection) → void

    HAL_Delay(2000);

    float ax, ay, az, gx, gy, gz;
    imu.accel(ax, ay, az);                        // Read 3-axis acceleration, (float&, float&, float&) → void m/s²
                                                  // converts raw accel registers to m/s² (16384 LSB/g at ±2g)
    imu.gyro(gx, gy, gz);                         // Read 3-axis angular rate, (float&, float&, float&) → void rad/s
                                                  // converts raw gyro registers to rad/s (131 LSB/(°/s) at ±250dps)
    float a[3], g[3], t;
    imu.read_all(a, g, t);                        // Read one coherent sample, (float[3], float[3], float&) → void m/s², rad/s, °C
                                                  // burst-reads registers 0x2D…0x3A so all three belong to one sample
    t = imu.temperature();                        // Read die temperature, () → float °C
                                                  // converts raw temp register: raw/333.87 + 21.0
    int16_t rax, ray, raz, rgx, rgy, rgz, rmx, rmy, rmz;
    imu.accel_raw(rax, ray, raz);                 // Read raw accel values, (int16_t&, int16_t&, int16_t&) → void
                                                  // returns signed 16-bit accelerometer counts
    imu.gyro_raw(rgx, rgy, rgz);                  // Read raw gyro values, (int16_t&, int16_t&, int16_t&) → void
                                                  // returns signed 16-bit gyroscope counts

    imu.configure_gyro(1);                        // Configure gyro range, (full_scale=0) → void
                                                  // sets GYRO_FS_SEL: 0=±250, 1=±500, 2=±1000, 3=±2000 dps
    imu.configure_accel(1);                       // Configure accel range, (full_scale=0) → void
                                                  // sets ACCEL_FS_SEL: 0=±2g, 1=±4g, 2=±8g, 3=±16g
    imu.configure_filters(3, 3, true, true);      // Configure low-pass filters, (gyro_dlpf=3, accel_dlpf=3, gyro_filter=true, accel_filter=true) → void
                                                  // sets *_DLPFCFG and *_FCHOICE; filter false bypasses the filter
    imu.configure_sample_rate(10, 10);            // Configure sample rate, (gyro_div=10, accel_div=10) → void
                                                  // sets the dividers; ODR = 1125 Hz / (1 + div)
    imu.set_sensors(true, true);                  // Power sensors, (accel=true, gyro=true) → void
                                                  // writes PWR_MGMT_2 DISABLE_ACCEL / DISABLE_GYRO
    imu.set_low_power(false, false, 0, 0);        // Configure duty-cycled mode, (accel=false, gyro=false, accel_avg=0, gyro_avg=0) → void
                                                  // writes LP_CONFIG and averaging; LP_EN is set last
    imu.set_gyro_offset(0.0f, 0.0f, 0.0f);        // Set gyro offsets, (x, y, z) rad/s → void
                                                  // writes the 16-bit offset-cancellation registers (0.0305 dps/LSB)
    int16_t ox, oy, oz;
    imu.get_accel_offset(ox, oy, oz);             // Read accel offset codes, (int16_t&, int16_t&, int16_t&) → void
                                                  // reads the factory-trimmed 15-bit offsets (0.98 mg/LSB)
    imu.set_accel_offset(ox, oy, oz);             // Write accel offset codes, (x, y, z) → void
                                                  // writes the 15-bit offsets back unchanged

    bool mag_ok = imu.enable_mag();               // Enable magnetometer, () → bool
    printf("mag enabled: %d\n", (int)imu.mag_enabled());  // Check whether the magnetometer is enabled, () → bool
                                                  // starts the I²C master and reads the AK09916 block continuously
    float mx = 0, my = 0, mz = 0;
    imu.mag(mx, my, mz);                          // Read 3-axis magnetic field, (float&, float&, float&) → bool µT
                                                  // converts raw counts at 0.15 µT/LSB; false on HOFL
    imu.mag_raw(rmx, rmy, rmz);                   // Read raw mag values, (int16_t&, int16_t&, int16_t&) → bool
                                                  // returns signed 16-bit magnetometer counts
    bool mag_ready = imu.mag_data_ready();        // Check magnetometer data ready, () → bool
                                                  // reads ST1.DRDY from the shadowed block
    imu.mag_set_mode(8);                          // Set magnetometer mode, (mode) → bool
                                                  // writes CNTL2: 0=off, 1=single, 2/4/6/8=continuous 1-4
    uint8_t who = 0;
    imu.aux_read_byte(0x0C, 0x01, who);           // Read auxiliary byte, (address, reg, uint8_t&) → bool
                                                  // reads AK09916 WIA2 (0x09) through I²C-master slave 4
    imu.aux_write_byte(0x0C, 0x31, 0x08);         // Write auxiliary byte, (address, reg, value) → bool
                                                  // writes AK09916 CNTL2 through slave 4

    bool ready = imu.data_ready();                // Check data ready flag, () → bool
                                                  // reads INT_STATUS_1.RAW_DATA_0_RDY_INT

    imu.enable_fifo(true, true, false);           // Enable FIFO sources, (accel=true, gyro=true, temp=false) → void
                                                  // sets FIFO_EN_2 and USER_CTRL.FIFO_EN, then resets the FIFO
    imu.set_fifo_mode(false);                     // Select FIFO mode, (snapshot=false) → void
                                                  // 0 = stream (overwrite oldest), 1 = snapshot (stop when full)
    HAL_Delay(50);
    uint16_t count = imu.fifo_count();            // Read FIFO byte count, () → uint16_t
                                                  // reads FIFO_COUNTH/L: number of bytes available
    uint8_t data[256];
    uint16_t read = imu.read_fifo(data, 256);     // Read FIFO data, (uint8_t*, uint16_t) → uint16_t
                                                  // reads available bytes from FIFO_R_W in chunks
    imu.reset_fifo();                             // Reset FIFO buffer, () → void
                                                  // asserts and de-asserts FIFO_RST

    imu.set_wake_on_motion(200.0f, true);         // Arm wake-on-motion, (threshold_mg, enabled=true) → void
                                                  // writes ACCEL_WOM_THR (4 mg/LSB) and ACCEL_INTEL_CTRL
    imu.set_interrupt_pin(false, false, true, false); // Configure INT1 pin, (active_low=false, open_drain=false, latch=false, any_read_clears=false) → void
                                                  // writes INT_PIN_CFG
    imu.enable_interrupt(ICM20948Full::SOURCE_DATA_READY); // Enable interrupt source, (source) → void
                                                  // sets the source's enable bit in INT_ENABLE*
    uint8_t status = imu.poll_interrupt();        // Read interrupt status, () → uint8_t
                                                  // reads INT_STATUS, _1, _2 (clearing them) into SOURCE_* bits
    imu.disable_interrupt(ICM20948Full::SOURCE_DATA_READY); // Disable interrupt source, (source) → void
                                                  // clears the source's enable bit

    float st_accel[3], st_gyro[3];
    imu.self_test(st_accel, st_gyro);             // Run self-test, (float[3], float[3]) → void
                                                  // raw response (enabled minus disabled) per axis; no pass/fail
    float tbc = imu.read_timebase_correction();   // Read PLL time-base correction, () → float %
                                                  // reads TIMEBASE_CORRECTION_PLL (0.079 %/LSB, signed)

    imu.set_sleep(true);                          // Enter sleep mode, (sleep=true) → void
                                                  // sets SLEEP bit in PWR_MGMT_1
    HAL_Delay(10);
    imu.set_sleep(false);                         // Wake from sleep, (sleep=true) → void
                                                  // clears SLEEP bit in PWR_MGMT_1

    printf("t=%.2f  mag=%.1f,%.1f,%.1f  ready=%d\r\n", t, mx, my, mz, (int)(ready));
    (void)ax; (void)ay; (void)az; (void)gx; (void)gy; (void)gz; (void)a; (void)g; (void)tbc; (void)st_accel; (void)st_gyro;
    (void)rax; (void)ray; (void)raz; (void)rgx; (void)rgy; (void)rgz; (void)rmx; (void)rmy; (void)rmz;
    (void)count; (void)read; (void)status; (void)who; (void)mag_ok; (void)mag_ready; (void)data;
    printf("Complete example done\r\n");
    while (true) HAL_Delay(1000);
}
