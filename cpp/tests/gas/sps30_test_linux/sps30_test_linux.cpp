#ifndef TEST_I2C_BUS
#define TEST_I2C_BUS 1
#endif

#include <stdio.h>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Sps30.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main() {
    I2CConnectionLinux connection(TEST_I2C_BUS, SPS30Minimal::ADDRESS);

    SPS30Full sensor(connection);                            // Create SPS30 driver, (connection)
    check_true(sensor.init(), "init");                       // Read article code, start measurement, () → bool

    char text[33];
    check_true(sensor.article_code(text, sizeof(text)) && text[0] != 0, "article_code");
    check_true(sensor.serial_number(text, sizeof(text)) && text[0] != 0, "serial_number");
    uint32_t interval = 0;
    check_true(sensor.get_cleaning_interval(interval), "get_cleaning_interval");
    SPS30Mass m;
    check_true(sensor.read(m) && m.pm1_0 >= 0.0f && m.pm10 <= 1000.0f, "read");
    check_true(m.pm1_0 <= m.pm2_5 && m.pm2_5 <= m.pm4_0 && m.pm4_0 <= m.pm10, "read_order");
    SPS30Measurement a;
    check_true(sensor.read_all(a) && a.typical_size_um >= 0.0f && a.typical_size_um <= 10.0f, "read_all");
    SPS30NumberConcentration n;
    check_true(sensor.read_number_concentration(n) && n.nc0_5 >= 0.0f && n.nc0_5 <= n.nc1_0 && n.nc1_0 <= n.nc10 &&
               n.nc10 <= 3000.0f, "read_number_concentration");
    bool ready = true;
    check_true(sensor.data_ready(ready) && !ready, "data_ready_after_read");
    usleep((1500) * 1000);
    check_true(sensor.data_ready(ready) && ready, "data_ready");
    check_true(sensor.read_word(0x0202) >= 0, "read_word");
    check_true(sensor.stop(), "stop");
    usleep((1500) * 1000);
    check_true(sensor.data_ready(ready) && !ready, "stopped");
    const uint8_t start_arg[2] = {0x03, 0x00};
    check_true(sensor.write_command(0x0010, start_arg, 2), "write_command");
    check_true(sensor.read(m), "read_after_write_command");
    check_true(sensor.reset(), "reset");
    check_true(sensor.start(), "start");
    check_true(sensor.read(m), "read_after_reset");
    check_true(sensor.stop(), "stop_end");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
