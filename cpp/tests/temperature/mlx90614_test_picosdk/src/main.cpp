#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "MLX90614.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);

    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate

    I2CConnectionPicoSDK connection(i2c0, MLX90614Minimal::I2C_ADDRESS);

    // SMBus part: bus at 100 kHz or less. Sleep is not exercised (no wake pin).
    MLX90614Minimal minimal(connection);
    minimal.init();
    MLX90614Full sensor(connection);                         // Create MLX90614 driver, (connection)
    sensor.init();                                           // No bus access, () → void
    sleep_ms(300);
    float obj = minimal.readObjectTemperature();
    check_true(obj >= -70.0f && obj <= 380.0f, "object_plausible");
    float amb = sensor.readAmbientTemperature();
    check_true(amb >= -40.0f && amb <= 125.0f, "ambient_plausible");
    float d = sensor.readRam(0x06) * 0.02f - 273.15f - amb;
    check_true(d < 1.0f && d > -1.0f, "ram_matches_ambient");
    sensor.readRawIr(1);
    check_true(sensor.lastError() == MLX90614Minimal::Error::OK, "raw_ir_read");
    uint16_t flags = sensor.readFlags();
    check_true((flags & MLX90614Full::FLAG_INIT) != 0, "flags_init");
    check_true((flags & MLX90614Full::FLAG_EEBUSY) == 0, "flags_not_busy");
    check_true(sensor.getAddress() == MLX90614Minimal::I2C_ADDRESS, "address_matches");
    check_true(sensor.readId() != 0, "id_nonzero");
    uint16_t config = sensor.getConfig();
    check_true(config == sensor.readEeprom(0x05), "config_matches_eeprom");
    check_true(((config >> 8) & 7) >= 4, "fir_code_valid");
    if (config & 0x40) {
        float t2 = sensor.readObject2Temperature();
        check_true(t2 >= -70.0f && t2 <= 380.0f, "object2_plausible");
    } else {
        sensor.readObject2Temperature();
        check_true(sensor.lastError() == MLX90614Minimal::Error::SINGLE_ZONE, "object2_single_zone");
    }
    float lo = 0, hi = 0;
    check_true(sensor.getRange(lo, hi) && lo <= hi, "range_ordered");

    float eps = sensor.getEmissivity();
    check_true(eps >= 0.1f && eps <= 1.0f, "emissivity_range");
    uint16_t word = sensor.readEeprom(0x04);
    check_true(sensor.writeEeprom(0x04, word) && sensor.readEeprom(0x04) == word, "emissivity_roundtrip");

    check_true(!sensor.writeEeprom(0x0F, 0) && sensor.lastError() == MLX90614Minimal::Error::PROTECTED, "write_eeprom_protected");
    check_true(!sensor.writeEeprom(0x1C, 0) && sensor.lastError() == MLX90614Minimal::Error::PROTECTED, "write_eeprom_id");
    sensor.readRawIr(3);
    check_true(sensor.lastError() == MLX90614Minimal::Error::INVALID_ARGUMENT, "raw_ir_channel");
    check_true(!sensor.wake() && sensor.lastError() == MLX90614Minimal::Error::NO_WAKE_PIN, "wake_without_pin");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
