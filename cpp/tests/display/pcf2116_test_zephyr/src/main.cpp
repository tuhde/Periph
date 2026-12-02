#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF2116.h"

#ifndef PCF2116_I2C_NODE
#define PCF2116_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef PCF2116_ADDR
#define PCF2116_ADDR 0x3A
#endif

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *dev = DEVICE_DT_GET(PCF2116_I2C_NODE);
    I2CConnectionZephyr connection(dev, PCF2116_ADDR);
    PCF2116Minimal lcd(connection);
    lcd.clear();
    lcd.print_at(0, 0, "PCF2116 test");
    lcd.set_cursor(30, 5);  // out of range, ignored
    lcd.write("caf\xC3\xA9");  // non-ASCII becomes '?'
    lcd.write_char(0x41);
    lcd.home();
    check_true(connection.ok(), "minimal");

    // The chip has no ID register and the drivers are write-only: every call must complete
    // without a bus error (a NACK sets ok() to false); the display is judged by eye.
    PCF2116Full full(connection);
    check_true(full.configure(PCF2116Full::LAYOUT_2X24, false) && full.lines() == 2 && full.columns() == 24,
               "configure");
    check_true(!full.configure(9), "configure_invalid");
    full.display(true);
    full.cursor(true, true);
    full.cursor(false, false);
    full.set_entry_mode(true, false);
    full.shift_display(true);
    full.shift_display(false);
    full.shift_cursor(true);
    full.shift_cursor(false);
    full.home();
    check_true(connection.ok(), "display_control");

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t codes[3] = {0, 1, 9};
    bool chars_ok = full.create_char(0, heart) && full.create_char(9, heart);
    full.write_chars(codes, sizeof(codes));
    check_true(chars_ok && !full.create_char(16, heart) && connection.ok(), "custom_chars");

    full.reset_by_instruction();
    check_true(connection.ok(), "reset_by_instruction");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return 0;
}
