// Blank or solid display? Check contrast (set_contrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
use std::thread::sleep;
use std::time::Duration;

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::st7032::Supply;
use periph::chips::display::St7032Full;
use periph::connection::charlcd::I2cCharLcd;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3E);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Two-row status display on a 2 x 16 I2C module (Newhaven NHD-C0216CiZ, 3.3 V).
    let link = I2cCharLcd::new(dev, Delay, addr); // Create I2C character LCD link, (i2c, delay, addr=0x3E)
    let mut lcd = St7032Full::new(link, 2, 16, Supply::V3_3, None).expect("init ST7032"); // Create ST7032 driver, (bus, lines=2, columns=16, supply=V3_3, contrast=None) → Result

    // --- Load the bar-graph characters ---
    // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
    // can grow one pixel column at a time.
    for index in 0..5u8 {
        let pattern = (0x1F << (4 - index)) & 0x1F;
        lcd.create_char(index, &[pattern; 8]).expect("glyph"); // Define user character, (index 0..7, rows[8]) → ()
    }

    // --- Title ---
    lcd.print_at(0, 0, "Periph ST7032").expect("print"); // Write text, (col, row, text) → ()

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

    // --- Contrast sweep ---
    for c in 24..=56u8 {
        lcd.set_contrast(c).expect("contrast"); // Contrast, (value 0..63) → ()
        sleep(Duration::from_millis(80));
    }
    lcd.set_contrast(40).expect("contrast"); // Contrast, (value 0..63) → ()

    // --- Marquee: shift the whole display ---
    lcd.print_at(0, 1, "Shifted display ").expect("print"); // Write text, (col, row, text) → ()
    for _ in 0..8 {
        lcd.shift_display(true).expect("shift"); // Shift display, (right) → ()
        sleep(Duration::from_millis(250));
    }
    lcd.return_home().expect("home"); // Return home, () → ()

    // --- Double-height message ---
    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.set_double_height(true).expect("double height"); // Double height, (on) → ()
    lcd.print_at(0, 0, "Periph ST7032").expect("print"); // Write text, (col, row, text) → ()
    sleep(Duration::from_secs(3));
    lcd.set_double_height(false).expect("double height"); // Double height, (on) → ()
    lcd.clear().expect("clear"); // Clear display, () → ()
}
