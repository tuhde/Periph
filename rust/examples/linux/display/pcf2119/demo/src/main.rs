use std::thread::sleep;
use std::time::Duration;

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::pcf2119::{Layout, Variant};
use periph::chips::display::Pcf2119Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3A);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // vlcd = Some(5.0) switches the internal LCD voltage generator on; use None with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is None).
    let mut lcd = Pcf2119Full::with_config(dev, Delay, addr, Variant::Pcf2119, 'A', Some(5.0)).expect("config"); // Create PCF2119 driver, (i2c, delay, addr=0x3A, variant, charset, vlcd)
    lcd.init().expect("init PCF2119"); // Run initialisation sequence, () → ()
    lcd.configure(Layout::TwoLines).expect("configure"); // Function set, (layout) → ()

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM (codes 8 and 9; codes 0..7 share the icon patterns).
    let degree = [0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00];
    let heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    lcd.create_char(8, &degree).expect("char"); // Define user character, (index 0..15, rows[8]) → ()
    lcd.create_char(9, &heart).expect("char"); // Define user character, (index 0..15, rows[8]) → ()

    // --- Static title line ---
    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.print_at(0, 0, "Periph PCF2119").expect("print"); // Write text, (col, row, text) → ()

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for seconds in 0..10 {
        lcd.set_cursor(0, 1).expect("cursor"); // Move cursor, (col, row) → ()
        lcd.write(&format!("Up {:3} s 21.5", seconds)).expect("write"); // Write text at the cursor, (text) → ()
        lcd.write_char(8).expect("write_char"); // Write raw character code, (code) → ()
        lcd.write("C").expect("write"); // Write text at the cursor, (text) → ()
        lcd.write_char(9).expect("write_char"); // Write raw character code, (code) → ()
        sleep(Duration::from_secs(1));
    }

    // --- Light the first 10 icons one by one ---
    // A module without icon segments shows nothing for the icon steps.
    for i in 0..10 {
        lcd.set_icon(i, true, false).expect("icon"); // Icon on/off, (index 0..159, on, blink) → ()
        sleep(Duration::from_millis(200));
    }

    // --- Let one icon blink ---
    lcd.set_icon(3, true, true).expect("icon"); // Icon on/off, (index 0..159, on, blink) → ()
    lcd.set_icon_mode(false, true, false).expect("icon mode"); // Icon control, (icons_only, blink, direct) → ()
    sleep(Duration::from_secs(3));
    lcd.set_icon_mode(false, false, false).expect("icon mode"); // Icon control, (icons_only, blink, direct) → ()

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

    // --- Rotate by 180 degrees and back ---
    lcd.set_orientation(true, true).expect("orientation"); // Mirror columns / rows, (mirror_columns, mirror_rows) → ()
    sleep(Duration::from_secs(2));
    lcd.set_orientation(false, false).expect("orientation"); // Mirror columns / rows, (mirror_columns, mirror_rows) → ()

    lcd.clear_icons().expect("clear_icons"); // All icons off, () → ()
    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.display(false).expect("display"); // Display on/off, (on) → ()
}
