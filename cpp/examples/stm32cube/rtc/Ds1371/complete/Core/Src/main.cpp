#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Ds1371.h"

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

static void show(const char* label, unsigned long value) {
    printf("%s %lu\r\n", label, value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02uT%02u:%02u:%02uZ weekday %u\r\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void onAlarm(uint8_t status) {
    printf("alarm status 0x%02X\r\n", status);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Ds1371Minimal::I2C_ADDRESS);
    Ds1371Full rtc(connection);                          // Create DS1371 Full driver, (connection)

    rtc.setSeconds(1798761600UL);                        // Write 32-bit counter, (seconds) → void
                                                          // one 4-byte write; resets the divider chain and clears OSF
    show("seconds", rtc.getSeconds());                   // Read 32-bit counter, () → uint32_t s
    Ds1371Minimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write UTC date/time, (DateTime) → bool
                                                          // converted to Unix seconds; weekday is only range-checked
    rtc.getDatetime(dt);                                 // Read UTC date/time, (DateTime&) → void
    showDt("utc", dt);

    show("osf", rtc.oscillatorStopped());                // Read oscillator stop flag, () → bool
    rtc.clearOscillatorFlag();                           // Clear OSF, () → void
    rtc.stopOscillator();                                // Stop oscillator (EOSC = 1), () → void
                                                          // low-power standby; the counter halts and OSF is set
    rtc.startOscillator();                               // Start oscillator (EOSC = 0), () → void
    show("control", rtc.getControl());                   // Read CONTROL, () → uint8_t

    rtc.setSquareWave(1);                                // Square wave on SQW/INT, (frequencyHz: 1/4096/8192/32768, 0 off) → bool
                                                          // INTCN = 0; 0 selects interrupt mode with AIE = 0 (pin idle)

    rtc.disableAlarm();                                  // Disable counter (WACE = AIE = 0), () → void
    const uint8_t ram[3] = {0x12, 0x34, 0x56};
    rtc.writeRam(ram);                                   // Write the 3 counter bytes as RAM, (data[3]) → void
    uint8_t back[3];
    rtc.readRam(back);                                   // Read the 3 counter bytes as RAM, (data[3]) → void
    show("ram0", back[0]);

    rtc.setAlarm(5, true);                               // Periodic alarm, (seconds: 1..16777215, enableInterrupt) → bool
                                                          // AF is set every 5 s; SQW/INT low until AF is cleared
    show("af", rtc.alarmFlag());                         // Read AF, () → bool
    rtc.clearAlarmFlag();                                // Clear AF, () → void

    rtc.setWatchdog(2048);                               // Arm watchdog, (ticks: 1..16777215) → bool
                                                          // timeout = ticks / 4096 s = 0.5 s; WDS must be low
    rtc.feedWatchdog();                                  // Reload watchdog, () → void
    show("watchdog", rtc.getWatchdog());                 // Read counter seed, () → uint32_t
                                                          // reading the counter also reloads the watchdog

    rtc.onInterrupt(onAlarm);                            // Subscribe to interrupts, (callback, intPin = nullptr) → void
                                                          // callback gets the pre-clear STATUS byte when AF was set
    rtc.enableInterrupt(Ds1371Full::SOURCE_ALARM);       // Alarm/watchdog mode + INTCN/AIE/WACE, (source) → bool
    show("status", rtc.pollInterrupt());                 // Read STATUS and clear AF, () → uint8_t
    rtc.disableInterrupt(Ds1371Full::SOURCE_ALARM);      // Clear AIE, WACE and INTCN, (source) → bool
    rtc.offInterrupt();                                  // Unsubscribe, () → void
}
