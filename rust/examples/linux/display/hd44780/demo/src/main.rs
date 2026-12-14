// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
use std::thread::sleep;
use std::time::Duration;

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::hd44780::Rom;
use periph::chips::display::Hd44780Full;
use periph::connection::charlcd::Pcf8574CharLcd;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x27);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Two-row status display on a 16 x 2 module behind a PCF8574 backpack. Instead of the backpack:
    //   I2cCharLcd::new(dev, Delay, 0x3E)                      AiP31068 / RW1063 (0x3C..0x3F)
    //   ParallelCharLcd::new(rs, e, [d4, d5, d6, d7], bl, Delay)   4-bit GPIO, R/W tied to GND
    let link = Pcf8574CharLcd::new(dev, Delay, addr); // Create backpack link, (i2c, delay, addr=0x27)
    let mut lcd = Hd44780Full::new(link, 16, 2, Rom::A00, false).expect("init HD44780"); // Create HD44780 driver, (bus, columns=16, rows=2, rom=A00, tall_font=false) → Result

    // --- Load the bar-graph characters ---
    // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
    // can grow one pixel column at a time.
    for index in 0..5u8 {
        let pattern = (0x1F << (4 - index)) & 0x1F;
        lcd.create_char(index, &[pattern; 8]).expect("glyph"); // Define user character, (index 0..7, rows[8]) → ()
    }

    // --- Title ---
    // The degree, ohm and micro signs prove that the ROM variant matches the module.
    lcd.print_at(0, 0, "Status 25°C Ω µ").expect("print"); // Write text, (col, row, text) → ()

    // --- Progress bar, ten updates per second ---
    // 16 cells of 5 columns give 80 steps.
    for step in 0..=80u8 {
        lcd.set_cursor(0, 1).expect("cursor"); // Move cursor, (col, row) → ()
        for _ in 0..step / 5 {
            lcd.write_char(4).expect("write"); // Write raw character code, (code) → ()
        }
        if step % 5 != 0 {
            lcd.write_char(step % 5 - 1).expect("write"); // Write raw character code, (code) → ()
        }
        sleep(Duration::from_millis(100));
    }

    // --- Scroll the title away and switch the backlight off ---
    for _ in 0..16 {
        lcd.shift_display(false).expect("shift"); // Shift display, (right) → ()
        sleep(Duration::from_millis(200));
    }
    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.backlight(false).expect("backlight"); // Backlight, (on) → ()
}
