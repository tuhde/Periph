#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Vcnl4200.h"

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
static void onFlags(uint8_t flags) {
    printf("interrupt 0x%02X\r\n", flags);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Vcnl4200Minimal::I2C_ADDRESS);
    Vcnl4200Full sensor(connection);                    // Create VCNL4200 Full driver, (connection)
    bool ok = sensor.init();                            // Check ID 0x1058, power on ALS 50 ms and PS 16 bit, () → bool
    // ERR_ID if the ID is not 0x1058 (mask 0xF0FF), ERR_BUS on a NACK; lastError() tells which
    show("init", ok);
    show("error", sensor.lastError());                  // Error of the last operation, () → int
    show("id", sensor.deviceId());                      // Read the ID register, () → uint16_t
    // 0x1058 for the VCNL4200 (bits 11:8 = version code); 0 on a bus error
    show("proximity", sensor.readProximity());          // Read proximity, () → uint16_t counts
    // PS_DATA; larger = closer
    showf("lux", sensor.readLux());                     // Read ambient light, () → float lux
    // ALS_DATA × sensitivity of the current integration time
    show("als", sensor.readAls());                      // Read raw ALS, () → uint16_t counts
    // ALS_DATA, 0–65535
    show("white", sensor.readWhite());                  // Read raw white channel, () → uint16_t counts
    // WHITE_DATA, 0–65535
    showf("sensitivity 400 ms", Vcnl4200Minimal::alsSensitivity(400));  // ALS resolution, (milliseconds) → float lx/count
    // static: 0.024, 0.012, 0.006, 0.003 lx/count
    showf("range 400 ms", Vcnl4200Minimal::alsMaxRange(400));  // ALS range, (milliseconds) → float lx
    // static: 1573, 786, 393, 197 lx

    sensor.setAlsIntegrationTime(100);                  // ALS integration time, (milliseconds 50/100/200/400) → bool
    // 100 ms = 0.012 lx/count, 786 lx range
    show("als it ms", sensor.getAlsIntegrationTime());  // ALS integration time, () → uint16_t ms
    // read back from ALS_CONF
    sensor.setAlsPersistence(2);                        // ALS persistence, (count 1/2/4/8) → bool
    // consecutive results outside the window
    sensor.setAlsInterruptChannel(false);               // ALS interrupt channel, (white) → bool
    // false = ALS channel, true = white channel
    sensor.setAlsThresholds(1000, 20000);               // ALS window, (low, high counts) → bool
    // counts = lux / sensitivity
    uint16_t low = 0, high = 0;
    sensor.getAlsThresholds(low, high);                 // ALS window, (low&, high&) → bool
    // ALS_THDL, ALS_THDH
    show("als low", low);
    show("als high", high);
    sensor.alsDisable();                                // ALS off, () → bool
    // ALS_SD = 1
    sensor.alsEnable();                                 // ALS on, () → bool
    // ALS_SD = 0; next result after one integration

    sensor.setPsResolution(16);                         // PS resolution, (bits 12/16) → bool
    // set before the thresholds
    sensor.setPsDuty(160);                              // IRED duty, (ratio 160/320/640/1280) → bool
    // on/off ratio 1/160
    sensor.setPsIntegrationTime(2.0f);                  // PS integration time, (t 1/1.5/2/4/8/9) → bool
    // in units of T
    sensor.setPsPersistence(2);                         // PS persistence, (count 1–4) → bool
    // consecutive hits for an interrupt
    sensor.setPsMultiPulse(2);                          // Multi-pulse, (count 1/2/4/8) → bool
    // IRED pulses per measurement
    sensor.setLedCurrent(100);                          // IRED current, (milliamperes 50–200) → bool
    // 50, 75, 100, 120, 140, 160, 180 or 200 mA
    sensor.setPsThresholds(1000, 3000);                 // PS window, (low away, high close) → bool
    // ERR_ARG above 4095 at 12 bit
    sensor.getPsThresholds(low, high);                  // PS window, (low&, high&) → bool
    // PS_THDL, PS_THDH
    show("ps low", low);
    show("ps high", high);
    sensor.setPsCancellation(0);                        // Cancellation, (level 0–65535) → bool
    // subtracted from every PS result
    sensor.setPsSunlight(true);                         // Sunlight, (cancel, doubleImmunity=false, capability1_5x=false, outputFF=false) → bool
    // PS_SC_EN; the flags set PS_SC_ADV, PS_SP and PS_SPO
    sensor.setPsSmartPersistence(true);                 // Smart persistence, (on) → bool
    // faster response with persistence > 1
    sensor.psDisable();                                 // PS off, () → bool
    // PS_SD = 1
    sensor.psEnable();                                  // PS on, () → bool
    // PS_SD = 0

    sensor.setPsActiveForce(true);                      // Active-force mode, (on) → bool
    // PS measures only on trigger
    show("triggered", sensor.triggerPs());              // One PS measurement, () → uint16_t counts
    // writes PS_TRIG, waits, reads PS_DATA
    sensor.setPsActiveForce(false);
    sensor.setPsLogicOutput(true);                      // Logic-output mode, (on) → bool
    // INT low while close, high once away
    waitMs(1000);
    sensor.setPsLogicOutput(false);

    show("status", sensor.status());                    // Interrupt flags, () → uint8_t
    // INT_FLAG high byte; reading clears it
    sensor.enableInterrupt(Vcnl4200Minimal::SOURCE_ALS_HIGH | Vcnl4200Minimal::SOURCE_PS_CLOSE);  // Enable sources, (source) → bool
    // ALS_INT_EN covers both ALS sources; ERR_MODE for ALS in logic-output mode
    show("pending", sensor.pollInterrupt());            // Pending flags, () → uint8_t
    // reads and clears INT_FLAG
    sensor.onInterrupt(onFlags);                        // Subscribe, (callback(flags), intPin=nullptr) → void
    // falling edge on INT; without a pin call service()
    for (int i = 0; i < 100; i++) {
        sensor.service();                               // Poll and deliver, () → void
        waitMs(100);
    }
    sensor.offInterrupt();                              // Unsubscribe, () → void
    sensor.disableInterrupt(Vcnl4200Minimal::SOURCE_ALS_HIGH | Vcnl4200Minimal::SOURCE_ALS_LOW | Vcnl4200Minimal::SOURCE_PS_CLOSE | Vcnl4200Minimal::SOURCE_PS_AWAY);  // Disable sources, (source) → bool
    // clears ALS_INT_EN and PS_INT
    while (1) {}
}
