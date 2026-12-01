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

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, MCP7940NMinimal::I2C_ADDRESS);
    MCP7940NMinimal rtc(connection);                       // Create MCP7940N driver, (connection)
    if (!rtc.valid()) show("MCP7940N not found", 0);     // Reads acknowledged, () → bool
    MCP7940NMinimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write date/time and start the oscillator, (DateTime) → bool
    while (true) {
        rtc.getDatetime(dt);                             // Read date/time, (DateTime&) → void
        showDt("time", dt);
        waitMs(1000);
    }
    return 0;
}
