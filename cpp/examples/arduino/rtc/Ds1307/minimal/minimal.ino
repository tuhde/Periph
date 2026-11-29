#include <Wire.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <Periph.h>

I2CConnection connection(Wire, Ds1307Minimal::I2C_ADDRESS);            // Create I²C connection, (wire, addr=0x68)

static void out(const char* fmt, ...) {
    char text[128];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(text, sizeof(text), fmt, ap);
    va_end(ap);
    Serial.print(text);
}
static void pause_ms(unsigned ms) { delay(ms); }

static void print_dt(const Ds1307Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
    Ds1307Minimal rtc(connection);                                     // Create DS1307 driver, (connection)

    while (true) {
        Ds1307Minimal::DateTime dt;
        rtc.getDatetime(dt);                                            // Read calendar clock, () → DateTime
        print_dt(dt);
        pause_ms(1000);
    }
}

void loop() {}
