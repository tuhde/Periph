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
static void waitMs(unsigned ms) {
    HAL_Delay(ms);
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
    if (!rtc.valid()) show("MCP7940N not found", 0);     // Reads acknowledged, () → bool

    // --- Power-fail time-stamps ---
    // Read them first: writing the weekday register (setDatetime, enableBattery)
    // clears PWRFAIL and the stamps.
    if (rtc.powerFailed()) {                             // Read PWRFAIL, () → bool
        MCP7940NFull::PowerFailTime down, up;
        rtc.readPowerFailTimes(down, up);                // Read time-stamps, (PowerFailTime&, PowerFailTime&) → void
        show("power down month", down.month); show("day", down.day); show("hour", down.hour); show("minute", down.minute);
        show("power up month", up.month); show("day", up.day); show("hour", up.hour); show("minute", up.minute);
    } else {
        show("no power failure logged", 0);
    }

    // --- Set the clock and start the oscillator ---
    MCP7940NMinimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write date/time, ST = 1, (DateTime) → bool
    rtc.enableBattery(true);                             // VBATEN = 1: keep time on VBAT, (on) → void
    for (int i = 0; i < 50 && !rtc.oscillatorRunning(); i++) waitMs(100);  // Read OSCRUN, () → bool
    show("oscillator running", rtc.oscillatorRunning());

    // --- The running clock ---
    for (int i = 0; i < 10; i++) {
        rtc.getDatetime(dt);                             // Read date/time, (DateTime&) → void
        showDt("time", dt);
        waitMs(1000);
    }

    // --- Two alarms through the interrupt callback ---
    // Alarm 0 at the next full minute (minutes match), alarm 1 at the next second.
    rtc.getDatetime(dt);
    MCP7940NFull::Alarm a0 = {0, (uint8_t)((dt.minute + 1) % 60), 0, 0, 1, 1, MCP7940NFull::MATCH_MINUTES,
                              false, false, false};
    MCP7940NFull::Alarm a1 = {(uint8_t)((dt.second + 1) % 60), 0, 0, 0, 1, 1, MCP7940NFull::MATCH_SECONDS,
                              false, false, false};
    rtc.setAlarm(0, a0);                                 // Program alarm, (index, Alarm) → bool
    rtc.setAlarm(1, a1);
    rtc.onInterrupt(onIrq);                              // Subscribe, (callback, intPin=nullptr) → void
                                                          // falling edge on MFP (ALMPOL = 0) if a pin is wired
    rtc.enableInterrupt(MCP7940NFull::SOURCE_ALARM0 | MCP7940NFull::SOURCE_ALARM1);  // ALMxEN = 1, SQWEN = 0, (source) → bool
    uint8_t seen = 0;
    for (int i = 0; i < 130 && seen != 3; i++) {         // up to 65 s
        seen |= rtc.pollInterrupt();                     // Read and clear alarm flags, () → uint8_t
        waitMs(500);
    }
    show("alarm 0 fired", (seen & MCP7940NFull::SOURCE_ALARM0) != 0);
    show("alarm 1 fired", (seen & MCP7940NFull::SOURCE_ALARM1) != 0);
    rtc.offInterrupt();                                  // Unsubscribe, () → void
    rtc.disableInterrupt(MCP7940NFull::SOURCE_ALARM0 | MCP7940NFull::SOURCE_ALARM1);  // ALMxEN = 0, (source) → bool

    // --- Battery-backed SRAM: a counter that survives VCC loss ---
    uint8_t count = 0;
    rtc.readSram(0, &count, 1);                          // Read SRAM, (address, data, length) → bool
    count++;
    rtc.writeSram(0, &count, 1);                         // Write SRAM, (address, data, length) → bool
    show("SRAM counter", count);

    // --- Digital trimming ---
    rtc.setTrim(10.0f);                                  // +10 ppm (add clocks), (ppm, coarse=false) → bool
    show("trim ppm x100", (unsigned long)(rtc.getTrim() * 100.0f + 0.5f));  // Read trim, () → float
}
