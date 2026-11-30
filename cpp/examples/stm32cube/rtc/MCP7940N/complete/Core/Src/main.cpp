#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "MCP7940N.h"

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
static void showDt(const char* label, const MCP7940NMinimal::DateTime& dt) {
    printf("%s %04u-%02u-%02u %02u:%02u:%02u weekday %u\r\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void onIrq(uint8_t status) {
    printf("interrupt status 0x%02X\r\n", status);
}

int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, MCP7940NMinimal::I2C_ADDRESS);
    MCP7940NFull rtc(connection);                          // Create MCP7940N Full driver, (connection)
    show("valid", rtc.valid());                          // Reads acknowledged, () → bool
                                                          // the constructor only reads RTCSEC/RTCWKDAY
    show("power failed", rtc.powerFailed());             // Read PWRFAIL, () → bool
    MCP7940NFull::PowerFailTime down, up;
    rtc.readPowerFailTimes(down, up);                    // Read time-stamps, (PowerFailTime&, PowerFailTime&) → void
                                                          // month, day, hour, minute; zero when PWRFAIL is clear
    show("power down month", down.month);
    show("power up minute", up.minute);
    rtc.clearPowerFail();                                // PWRFAIL = 0, () → void
                                                          // also resets the time-stamps

    MCP7940NMinimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write date/time, (DateTime) → bool
                                                          // 24-hour mode, ST = 1; weekday 0 = Sunday; clears PWRFAIL
    rtc.getDatetime(dt);                                 // Read date/time, (DateTime&) → void
    showDt("time", dt);
    show("leap year", rtc.isLeapYear());                 // Read LPYR, () → bool

    rtc.enableBattery(true);                             // VBATEN, (on) → void
                                                          // without it the clock stops when VCC fails
    rtc.stopOscillator();                                // ST = 0, () → void
    rtc.startOscillator();                               // ST = 1, () → void
    show("running", rtc.oscillatorRunning());            // Read OSCRUN, () → bool

    MCP7940NFull::Alarm a0 = {30, 0, 12, 5, 1, 1, MCP7940NFull::MATCH_ALL, false, false, false};
    rtc.setAlarm(0, a0);                                 // Program alarm, (index, Alarm) → bool
                                                          // clears ALMxIF and sets ALMxEN; MATCH_* selects the compared fields
    MCP7940NFull::Alarm a1 = {0, 15, 0, 0, 1, 1, MCP7940NFull::MATCH_MINUTES, true, false, false};
    rtc.setAlarm(1, a1);                                 // activeHigh sets ALMPOL, shared by both alarms
    MCP7940NFull::Alarm got;
    rtc.getAlarm(0, got);                                // Decode alarm, (index, Alarm&) → bool
    show("alarm 0 hour", got.hour);
    show("alarm 0 flag", rtc.alarmFlag(0));              // Read ALMxIF, (index) → bool
    rtc.clearAlarmFlag(0);                               // ALMxIF = 0, (index) → bool
    rtc.disableAlarm(1);                                 // ALMxEN = 0, (index) → bool

    rtc.setSquareWave(1);                                // MFP square wave, (frequencyHz: 1/4096/8192/32768/64, 0 = off) → bool
                                                          // clears both alarm enables; 64 = coarse-trim output
    rtc.setSquareWave(0);
    rtc.disableAlarm(0);
    rtc.setOutput(true);                                 // MFP general-purpose output, (level) → void
                                                          // only with SQWEN = 0 and both alarms off

    rtc.setTrim(10.0f);                                  // Digital trim, (ppm, coarse=false) → bool
                                                          // ≈ 1.017 ppm per step, ±129 ppm; positive = add clocks
    show("trim ppm x100", (unsigned long)(rtc.getTrim() * 100.0f + 0.5f));  // Read trim, () → float
    rtc.useExternalClock(false);                         // EXTOSC, (on) → void

    const uint8_t msg[6] = {'P', 'e', 'r', 'i', 'p', 'h'};
    rtc.writeSram(0, msg, 6);                            // Write SRAM, (address, data, length) → bool
    uint8_t sram[6];
    rtc.readSram(0, sram, 6);                            // Read SRAM, (address, data, length) → bool
    show("sram[0]", sram[0]);

    rtc.onInterrupt(onIrq);                              // Subscribe, (callback, intPin=nullptr) → void
                                                          // MFP edge per ALMPOL; without a pin call pollInterrupt()
    rtc.enableInterrupt(MCP7940NFull::SOURCE_ALARM0 | MCP7940NFull::SOURCE_ALARM1);  // ALMxEN = 1, SQWEN = 0, (source) → bool
    show("flags", rtc.pollInterrupt());                  // Read and clear alarm flags, () → uint8_t
    rtc.disableInterrupt(MCP7940NFull::SOURCE_ALARM0 | MCP7940NFull::SOURCE_ALARM1);  // ALMxEN = 0, (source) → bool
    rtc.offInterrupt();                                  // Unsubscribe, () → void
}
