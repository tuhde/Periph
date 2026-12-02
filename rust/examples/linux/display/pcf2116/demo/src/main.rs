use std::thread::sleep;
use std::time::Duration;

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::pcf2116::Layout;
use periph::chips::display::Pcf2116Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3A);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut lcd = Pcf2116Full::new(dev, Delay, addr); // Create PCF2116 driver, (i2c, delay, addr=0x3A)
    lcd.init().expect("init PCF2116"); // Run initialisation sequence, () → ()
    lcd.configure(Layout::TwoLines24, false).expect("configure"); // Function set, (layout, generator) → ()

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM; they are written to the display as codes 0 and 1.
    let degree = [0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00];
    let heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    lcd.create_char(0, &degree).expect("char"); // Define user character, (index 0..15, rows[8]) → ()
    lcd.create_char(1, &heart).expect("char"); // Define user character, (index 0..15, rows[8]) → ()

    // --- Static title line ---
    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.print_at(0, 0, "Periph PCF2116 status").expect("print"); // Write text, (col, row, text) → ()

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for seconds in 0..10 {
        lcd.set_cursor(0, 1).expect("cursor"); // Move cursor, (col, row) → ()
        lcd.write(&format!("Up {:3} s  21.5", seconds)).expect("write"); // Write text at the cursor, (text) → ()
        lcd.write_char(0).expect("write_char"); // Write raw character code, (code) → ()
        lcd.write("C ").expect("write"); // Write text at the cursor, (text) → ()
        lcd.write_char(1).expect("write_char"); // Write raw character code, (code) → ()
        sleep(Duration::from_secs(1));
    }

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for _ in 0..8 {
        lcd.shift_display(false).expect("shift"); // Shift display, (right) → ()
        sleep(Duration::from_millis(200));
    }
    for _ in 0..8 {
        lcd.shift_display(true).expect("shift"); // Shift display, (right) → ()
        sleep(Duration::from_millis(200));
    }
    lcd.home().expect("home"); // Return home, () → ()

    // --- Cursor and blink ---
    lcd.set_cursor(21, 0).expect("cursor"); // Move cursor, (col, row) → ()
    lcd.cursor(true, false).expect("cursor"); // Cursor, (on, blink) → ()
    sleep(Duration::from_millis(1500));
    lcd.cursor(true, true).expect("cursor"); // Cursor, (on, blink) → ()
    sleep(Duration::from_millis(1500));
    lcd.cursor(false, false).expect("cursor"); // Cursor, (on, blink) → ()

    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.display(false).expect("display"); // Display on/off, (on) → ()
}
