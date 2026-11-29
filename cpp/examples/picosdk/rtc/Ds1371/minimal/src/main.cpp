#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Ds1371.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02uT%02u:%02u:%02uZ weekday %u\n", label, dt.year, dt.month, dt.day,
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
    I2CConnectionPicoSDK connection(i2c0, Ds1371Minimal::I2C_ADDRESS);
    Ds1371Minimal rtc(connection);                       // Create DS1371 driver, (connection)

    while (true) {
        uint32_t seconds = rtc.getSeconds();                 // Read 32-bit counter, () → uint32_t s since 1970-01-01 UTC
        Ds1371Minimal::DateTime dt;
        rtc.getDatetime(dt);                                 // Read UTC date/time, (DateTime&) → void
        show("seconds", seconds);
        showDt("utc", dt);
        waitMs(1000);
    }
    return 0;
}
