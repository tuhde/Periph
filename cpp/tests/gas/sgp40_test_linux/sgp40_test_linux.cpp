#ifndef TEST_I2C_BUS
#define TEST_I2C_BUS 1
#endif

#include <stdio.h>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Sgp40.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main() {
    I2CConnectionLinux connection(TEST_I2C_BUS, SGP40Minimal::ADDRESS);

    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    check_true(sensor.init(), "init");                       // Read serial number, () → bool

    uint64_t serial = 0;
    check_true(sensor.serial_number(serial) && serial > 0 && serial < (1ULL << 48), "serial_number");
    bool passed = false;
    check_true(sensor.self_test(passed) && passed, "self_test");
    SGP40Measurement m;
    check_true(sensor.read(m) && m.voc_raw > 0 && m.voc_raw < 0xFFFF && m.voc_index == 0, "read");
    usleep((1000) * 1000);
    uint16_t raw = 0;
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "read_raw");
    usleep((1000) * 1000);
    check_true(sensor.read_raw(raw, 45.0f, 22.5f) && raw > 0 && raw < 0xFFFF, "read_raw_compensated");
    usleep((1000) * 1000);
    int32_t index = -1;
    check_true(sensor.read_voc_index(index) && index >= 0 && index <= 500, "read_voc_index");
    sensor.set_compensation(45.0f, 22.5f);
    usleep((1000) * 1000);
    check_true(sensor.read(m) && m.voc_raw > 0, "set_compensation");
    sensor.clear_compensation();
    sensor.reset_algorithm();
    check_true(sensor.read_voc_index(index) && index == 0, "reset_algorithm");
    usleep((1000) * 1000);
    check_true(sensor.read_word(0x3682) == (int32_t)(serial >> 32), "read_word");
    const uint8_t compensation[4] = {0x80, 0x00, 0x66, 0x66};
    check_true(sensor.write_command(0x260F, compensation, 4), "write_command");
    usleep((50) * 1000);
    check_true(sensor.heater_off(), "heater_off");
    usleep((1000) * 1000);
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "after_heater_off");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
