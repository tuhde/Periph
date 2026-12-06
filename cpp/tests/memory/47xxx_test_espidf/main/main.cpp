#include <stdio.h>
#include <string.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "47XXX.h"

static int passed = 0;
static int failed = 0;

static void check_true(const char *label, bool cond) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x50;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    dev_cfg.device_address = 0x18;
    i2c_master_dev_handle_t ctrl_dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &ctrl_dev);

    I2CConnectionESPIDF connection(dev, nullptr, nullptr, 2);
    I2CConnectionESPIDF control(ctrl_dev, nullptr, nullptr, 1);
    EERAM47XXXFull ram(connection, 512, control);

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

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
