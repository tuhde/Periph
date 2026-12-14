#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF8574CharLcdConnection.h"
#include "HD44780.h"

#ifndef HD44780_I2C_NODE
#define HD44780_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef HD44780_ADDR
#define HD44780_ADDR 0x27
#endif

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *dev = DEVICE_DT_GET(HD44780_I2C_NODE);
    I2CConnectionZephyr connection(dev, HD44780_ADDR);
    PCF8574CharLcdConnection link(connection);
    HD44780Minimal lcd(link);
    lcd.clear();
    lcd.print_at(0, 0, "HD44780 test");
    lcd.set_cursor(30, 5);  // out of range, ignored
    lcd.write("21\xC2\xB0""C");
    lcd.write_char(0x41);
    lcd.home();
    check_true(lcd.valid() && connection.ok(), "minimal");

    // The driver is write-only: every call must complete without a bus error (a NACK sets
    // ok() to false); the display is judged by eye.
    HD44780Full full(link);
    full.display(true);
    full.cursor(true, true);
    full.cursor(false);
    full.set_entry_mode(true, false);
    full.shift_display(true);
    full.shift_display(false);
    full.shift_cursor(true);
    full.shift_cursor(false);
    full.set_ddram_address(0x10);
    full.home();
    check_true(connection.ok(), "display_control");

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    const bool chars_ok = full.create_char(0, heart) && !full.create_char(8, heart);
    full.set_cursor(0, 1);
    full.write_char(0);
    full.backlight(false);
    full.backlight(true);
    full.send_command(0x0C);
    full.send_data(0x2A);
    check_true(chars_ok && connection.ok(), "custom_char_and_raw");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return 0;
}
