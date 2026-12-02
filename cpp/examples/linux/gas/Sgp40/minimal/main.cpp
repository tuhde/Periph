#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Sgp40.h"

int main() {
    I2CConnectionLinux connection(1, SGP40Minimal::ADDRESS);

    SGP40Minimal sensor(connection);                         // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP40Measurement m;
        if (sensor.read(m)) {                                // Measure VOC signal, (measurement&) → bool {voc_raw ticks, voc_index}
            printf("raw %u  VOC index %ld\n", (unsigned)m.voc_raw, (long)m.voc_index);
        } else {
            printf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        usleep((1000) * 1000);
    }
    return 0;
}
