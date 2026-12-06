#include <Wire.h>
#include <Periph.h>
#include <string.h>

#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_I2C_FREQ
#define TEST_I2C_FREQ 400000
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x50
#endif

I2CConnection connection(Wire, TEST_ADDR, nullptr, nullptr, 2);
I2CConnection control(Wire, TEST_ADDR - 0x38);
EERAM47XXXFull ram(connection, 512, control);

static int passed = 0;
static int failed = 0;

static void check_true(const char* label, bool condition) {
    if (condition) {
        Serial.print("PASS "); Serial.println(label);
        passed++;
    } else {
        Serial.print("FAIL "); Serial.println(label);
        failed++;
    }
}

void setup() {
    Serial.begin(115200);
    delay(2000);

#if defined(ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, TEST_I2C_FREQ);
#else
    Wire.begin();
    Wire.setClock(TEST_I2C_FREQ);
#endif

    check_true("size", ram.size() == 512);

    ram.write_byte(0x0010, 0x5A);
    check_true("write_byte/read_byte round-trip", ram.read_byte(0x0010) == 0x5A);

    uint8_t data[100];
    uint8_t back[100];
    for (uint8_t i = 0; i < 100; i++) data[i] = i;
    ram.write(0x0100, data, 100);
    ram.read(0x0100, back, 100);
    check_true("chunked write/read round-trip", memcmp(data, back, 100) == 0);

    ram.fill(0x0100, 100, 0xC3);
    ram.read(0x0100, back, 100);
    bool filled = true;
    for (uint8_t i = 0; i < 100; i++) filled = filled && back[i] == 0xC3;
    check_true("fill", filled);

    const uint8_t tail[2] = {0x12, 0x34};
    uint8_t tail_back[2] = {0, 0};
    ram.write(0x01FE, tail, 2);
    ram.read(0x01FE, tail_back, 2);
    check_true("last bytes round-trip", tail_back[0] == 0x12 && tail_back[1] == 0x34);

    check_true("wrap rejected", !ram.read(0x01FF, tail_back, 2));

    ram.set_auto_store(true);
    check_true("auto_store_enabled", ram.auto_store_enabled());
    ram.write_byte(0x0020, 0x01);
    check_true("array_modified after write", ram.array_modified());
    ram.set_block_protect(0);
    check_true("block_protect 0", ram.block_protect() == 0);
    ram.clear_event();
    check_true("event cleared", !ram.event());

    // Store, scramble, Recall: the stored value must return.
    const uint8_t magic[4] = {0xDE, 0xAD, 0xBE, 0xEF};
    const uint8_t scrambled[4] = {0xFF, 0xFF, 0xFF, 0xFF};
    uint8_t magic_back[4];
    ram.write(0x0000, magic, 4);
    ram.store();
    check_true("array_modified cleared by store", !ram.array_modified());
    ram.write(0x0000, scrambled, 4);
    ram.recall();
    ram.read(0x0000, magic_back, 4);
    check_true("recall restores stored data", memcmp(magic, magic_back, 4) == 0);

    // Block protect: upper 1/64 (0x1F8-0x1FF) NACKs writes; the byte stays.
    ram.write_byte(0x01FF, 0x11);
    ram.set_block_protect(1);
    check_true("block_protect 1", ram.block_protect() == 1);
    ram.write_byte(0x01FF, 0x22);
    check_true("protected byte unchanged", ram.read_byte(0x01FF) == 0x11);
    ram.set_block_protect(0);

    Serial.print("===DONE: ");
    Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {
    delay(1000);
}
