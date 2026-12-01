#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Sgp30.h"

int main() {
    I2CConnectionLinux connection(1, SGP30Minimal::ADDRESS);

    SGP30Minimal sensor(connection);                         // Create SGP30 driver, (connection)
    sensor.init();                                           // Read serial ID, Init_air_quality, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP30Measurement m;
        if (sensor.read(m)) {                                // Measure air quality, (measurement&) → bool {co2eq_ppm ppm, tvoc_ppb ppb}
            printf("CO2eq %u ppm  TVOC %u ppb\n", (unsigned)m.co2eq_ppm, (unsigned)m.tvoc_ppb);
        } else {
            printf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        usleep((1000) * 1000);
    }
    return 0;
}
