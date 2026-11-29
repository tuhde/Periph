#include <stdio.h>
#include <stm32f4xx_hal.h>
#include "system_clock_config.h"
#include "I2CConnectionSTM32Cube.h"
#include "Tsl2591.h"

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

static void onTsl2591Interrupt(uint8_t status) {
    printf("interrupt 0x%02X\n", status);
}
int main(void) {
    HAL_Init();
    SystemClock_Config();
    gpio_clocks_init();
    uart2_init();
    i2c1_init();
    I2CConnectionSTM32Cube connection(&hi2c1, Tsl2591Minimal::I2C_ADDRESS);
    Tsl2591Full sensor(connection);                     // Create TSL2591 Full driver, (connection)
    bool ok = sensor.init();                            // Check ID, medium gain, 100 ms, wait for AVALID, () → bool
    // ERR_ID if ID ≠ 0x50, ERR_TIMEOUT if AVALID does not come up
    int id = sensor.deviceId();                         // Read the ID register, () → int
    // 0x50 for the TSL2591 / TSL25911; -1 on a bus error
    printf("init %d id 0x%02X\n", (int)ok, id);
    float lx = sensor.read();                           // Read illuminance, () → float lux
    // NAN with lastError() = ERR_SATURATED on a saturated channel
    printf("lux %.2f error %d\n", (double)lx, sensor.lastError());  // Error of the last operation, () → int
    lx = sensor.readLux();                              // Read illuminance, () → float lux
    // same as read()
    uint16_t ch0 = 0, ch1 = 0;
    sensor.readRaw(ch0, ch1);                           // Read both channels, (ch0&, ch1&) → bool
    // one block read at 0xB4: ch0 visible+IR, ch1 IR
    printf("ch0 %u ch1 %u\n", (unsigned)ch0, (unsigned)ch1);
    float calc = sensor.luxFromRaw(ch0, ch1, Tsl2591Minimal::GAIN_MEDIUM, Tsl2591Minimal::ATIME_100MS);  // Lux from counts, (ch0, ch1, gain, atime) → float lux
    // pure computation of the ams formula, no bus access
    float calc2 = Tsl2591Minimal::calculateLux(ch0, ch1, Tsl2591Minimal::GAIN_MEDIUM, Tsl2591Minimal::ATIME_100MS);  // Lux from counts, (ch0, ch1, gain, atime) → float lux
    // static form of luxFromRaw()
    printf("calculated %.2f %.2f lx\n", (double)calc, (double)calc2);
    printf("full scale %u\n", (unsigned)Tsl2591Minimal::saturationCount(Tsl2591Minimal::ATIME_100MS));  // Full-scale count, (atime) → uint16_t
    // 36863 at 100 ms, 65535 at 200 ms and longer

    sensor.setGain(Tsl2591Minimal::GAIN_HIGH);          // Set ADC gain, (gain GAIN_LOW…GAIN_MAX) → bool
    // ≈ 428×; restarts the integration
    sensor.setIntegrationTime(Tsl2591Minimal::ATIME_300MS);  // Set integration time, (atime 0–5) → bool
    // 300 ms; restarts the integration
    printf("gain 0x%02X atime %d\n", sensor.getGain(), sensor.getIntegrationTime());  // Current settings, () → uint8_t
    // GAIN_LOW 0x00 … GAIN_MAX 0x30; ATIME_100MS 0 … ATIME_600MS 5
    printf("integration %.1f s\n", (double)sensor.integrationTime());  // Integration time, () → float s
    // (ATIME + 1) × 0.1
    int gain = sensor.autoGain();                       // Auto-gain, (minCount=100, maxCount=30000) → int
    // steps the gain until ch0 lies within the limits; -1 on a bus error
    printf("auto gain 0x%02X\n", gain);
    sensor.setIntegrationTime(Tsl2591Minimal::ATIME_100MS);

    bool valid = sensor.dataValid();                    // Integration complete, () → bool
    // STATUS.AVALID
    Tsl2591Full::Status st = sensor.status();           // Decoded status, () → Status
    // avalid, aint, npintr
    printf("valid %d avalid %d aint %d npintr %d\n", (int)valid, (int)st.avalid, (int)st.aint, (int)st.npintr);

    sensor.setThresholds(100, 20000);                   // Set persist window, (low, high counts, noPersist=false) → bool
    // AILT/AIHT, compared with channel 0
    sensor.setThresholds(50, 30000, true);              // Set no-persist window, (low, high, noPersist=true) → bool
    // NPAILT/NPAIHT, bypasses the persist filter
    sensor.setPersistence(3);                           // Persist filter, (cycles 0–60) → bool
    // 3 consecutive out-of-range cycles raise AINT
    sensor.setSleepAfterInterrupt(false);               // Sleep after interrupt, (enabled) → bool
    // ENABLE.SAI: power down after an interrupt cycle
    sensor.enableInterrupt(Tsl2591Minimal::SOURCE_ALS); // Enable interrupt source, (source) → bool
    // ENABLE.AIEN drives INT on AINT
    sensor.forceInterrupt();                            // Force an interrupt, () → bool
    // special function 0xE4 sets AINT and NPINTR
    uint8_t pending = sensor.pollInterrupt();           // Pending sources, () → uint8_t
    // reads STATUS and clears what it reports
    printf("pending 0x%02X\n", pending);
    sensor.clearInterrupt(false, true);                 // Clear interrupts, (noPersist=false, both=false) → bool
    // 0xE6 ALS, 0xEA no-persist, 0xE7 both
    sensor.onInterrupt(onTsl2591Interrupt);             // Subscribe, (callback(status), intPin=nullptr) → void
    // falling edge on INT; without a pin call service()
    for (int i = 0; i < 20; i++) {
        sensor.service();                               // Poll and deliver, () → void
        // calls the callback when pollInterrupt() reports a source
        HAL_Delay(500);
    }
    sensor.offInterrupt();                              // Unsubscribe, () → void
    sensor.disableInterrupt(Tsl2591Minimal::SOURCE_ALS | Tsl2591Minimal::SOURCE_NO_PERSIST);  // Disable interrupt sources, (source) → bool
    // clears ENABLE.AIEN / NPIEN

    sensor.disable();                                   // Power down, () → bool
    // ENABLE.PON = AEN = 0
    sensor.enable();                                    // Power up, () → bool
    // ENABLE.PON | AEN; first data after one integration
    sensor.setGain(Tsl2591Minimal::GAIN_LOW);
    sensor.reset();                                     // Reset the chip, () → bool
    // CONFIG.SRESET, then the Minimal defaults again
    printf("after reset %.2f lx\n", (double)sensor.read());
    while (1) {}
}
