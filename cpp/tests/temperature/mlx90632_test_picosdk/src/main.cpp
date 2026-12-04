#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Mlx90632.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);

    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate

    I2CConnectionPicoSDK connection(i2c0, Mlx90632Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

    Mlx90632Minimal minimal(connection);
    check_true(minimal.init(), "minimal_init");
    float obj = 0, amb = 0;
    check_true(minimal.read(obj, amb) && amb > -20.0f && amb < 85.0f && obj > -40.0f && obj < 200.0f, "minimal_read");

    Mlx90632Full sensor(connection);
    check_true(sensor.init(), "full_init");
    uint16_t status = sensor.readRegister(0x3FFF);
    check_true((status & 0x0100) != 0, "brown_out_set");
    check_true((status & 0x0200) == 0, "eeprom_idle");
    uint16_t code = sensor.productCode();
    check_true(code != 0 && code != 0xFFFF, "product_code");
    uint16_t id[3] = {0, 0, 0};
    check_true(sensor.chipId(id) && (id[0] | id[1] | id[2]) != 0, "chip_id");
    float o = sensor.readObject();
    check_true(o > -40.0f && o < 200.0f, "read_object");
    float a = sensor.readAmbient();
    check_true(a > -20.0f && a < 85.0f, "read_ambient");
    int16_t raw[9];
    check_true(sensor.readRaw(raw) == 6, "read_raw");
    uint8_t pos = sensor.cyclePosition();
    check_true(pos == 1 || pos == 2, "cycle_position");
    sensor.clearNewData();
    check_true(!sensor.newData(), "new_data_cleared");
    sleep_ms(2500);
    check_true(sensor.newData(), "new_data_set");

    check_true(sensor.setEmissivity(0.95f) && sensor.getEmissivity() > 0.949f && sensor.getEmissivity() < 0.951f, "emissivity_set");
    sensor.setEmissivity(1.0f);
    check_true(!sensor.setEmissivity(0.0f), "emissivity_range");

    sensor.setMode(Mlx90632Mode::STEP);
    check_true((sensor.readRegister(0x3001) & 0x0006) == 0x0004, "mode_step");
    check_true(sensor.measureOnce(o, a) && o > -40.0f && o < 200.0f && a > -20.0f && a < 85.0f, "measure_once");
    sensor.setMode(Mlx90632Mode::CONTINUOUS);
    uint16_t control = sensor.readRegister(0x3001);
    check_true((control & 0x0006) == 0x0006, "mode_continuous");

    float rate = sensor.getRefreshRate();
    check_true(rate >= 0.5f && rate <= 64.0f, "refresh_rate");
    check_true(!sensor.setRefreshRate(2.0f) && sensor.lastError() == Mlx90632Minimal::Error::EEPROM_GUARD, "refresh_rate_guard");
    check_true(!sensor.writeRegister(0x24D5, 0) && sensor.lastError() == Mlx90632Minimal::Error::PROTECTED, "write_register_eeprom");
    check_true(sensor.writeRegister(0x3001, control), "write_register");

    check_true(sensor.softReset(), "soft_reset");
    check_true((sensor.readRegister(0x3FFF) & 0x0100) != 0, "soft_reset_brown_out");
    a = sensor.readAmbient();
    check_true(a > -20.0f && a < 85.0f, "after_reset");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
