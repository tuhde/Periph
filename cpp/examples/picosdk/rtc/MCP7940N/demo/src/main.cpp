#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "MCP7940N.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const MCP7940NMinimal::DateTime& dt) {
    printf("%s %04u-%02u-%02u %02u:%02u:%02u weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    sleep_ms(ms);
}
static void onIrq(uint8_t status) {
    printf("interrupt status 0x%02X\n", status);
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, MCP7940NMinimal::I2C_ADDRESS);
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
    return 0;
}
