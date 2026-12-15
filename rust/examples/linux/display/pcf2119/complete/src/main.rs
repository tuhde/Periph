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
    // layouts: TwoLines, OneLine, OneLineMux9
    println!("{} x {}", lcd.rows(), lcd.columns()); // Current layout, () → u8, u8
    lcd.set_vlcd(Some(5.0)).expect("vlcd"); // Character-mode LCD voltage, (volts: Option<f32>) → () — 2.2 .. 6.5 V, None = generator off
    lcd.set_icon_vlcd(Some(5.0)).expect("vlcd"); // Icon-mode LCD voltage, (volts: Option<f32>) → ()
    lcd.set_voltage_multiplier(4).expect("stages"); // HV generator stages, (stages 2..4) → ()
    lcd.set_temperature_coefficient(0).expect("tc"); // Temperature coefficient, (level 0..3) → ()
    lcd.clear().expect("clear"); // Clear display, () → ()
    // fills DDRAM with spaces, cursor to home (2 ms)
    lcd.print_at(0, 0, "Complete example").expect("print"); // Write text, (col, row, text) → ()
    lcd.set_cursor(0, 1).expect("cursor"); // Move cursor, (col, row) → ()
    lcd.write("Cursor + blink").expect("write"); // Write text at the cursor, (text) → ()
    lcd.cursor(true, true).expect("cursor"); // Cursor, (on, blink) → ()
    sleep(Duration::from_secs(2));
    lcd.cursor(false, false).expect("cursor"); // Cursor, (on, blink) → ()

    let heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    let arrow = [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00];
    lcd.create_char(8, &heart).expect("char"); // Define user character, (index 0..15, rows[8]) → ()
    // 8 rows of 5 bits into CGRAM, address counter back where it was
    lcd.create_char(9, &arrow).expect("char"); // Define user character, (index 0..15, rows[8]) → ()
    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.set_cursor(0, 0).expect("cursor"); // Move cursor, (col, row) → ()
    lcd.write("I ").expect("write"); // Write text at the cursor, (text) → ()
    lcd.write_char(8).expect("write_char"); // Write raw character code, (code) → ()
    lcd.write_chars(&[0x20, 0x41, 0x42, 0x43, 0x20, 9]).expect("write_chars"); // Write raw character codes, (codes) → ()
    sleep(Duration::from_secs(2));

    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.set_entry_mode(true, false).expect("entry"); // Entry mode, (increment, shift) → ()
    lcd.print_at(0, 0, "Shift display ->").expect("print"); // Write text, (col, row, text) → ()
    lcd.print_at(0, 1, "0123456789ABCDEF").expect("print"); // Write text, (col, row, text) → ()
    sleep(Duration::from_secs(1));
    for _ in 0..6 {
        lcd.shift_display(true).expect("shift"); // Shift display, (right) → ()
        sleep(Duration::from_millis(300));
    }
    lcd.home().expect("home"); // Return home, () → () — undoes the display shift
    lcd.shift_cursor(true).expect("shift"); // Shift cursor, (right) → ()
    sleep(Duration::from_secs(1));

    lcd.set_icon(0, true, false).expect("icon"); // Icon on/off, (index 0..159, on, blink) → ()
    lcd.set_icon(1, true, true).expect("icon"); // Icon on/off, (index 0..159, on, blink) → ()
    lcd.set_icon_mode(false, true, false).expect("icon mode"); // Icon control, (icons_only, blink, direct) → () — direct must NOT be used with an external VLCD supply
    sleep(Duration::from_millis(1500));
    lcd.clear_icons().expect("clear_icons"); // All icons off, () → ()
    lcd.set_orientation(true, true).expect("orientation"); // Mirror columns / rows, (mirror_columns, mirror_rows) → ()
    sleep(Duration::from_secs(1));
    lcd.set_orientation(false, false).expect("orientation"); // Mirror columns / rows, (mirror_columns, mirror_rows) → ()
    lcd.set_screen(false).expect("screen"); // Split-screen column connection, (mirrored) → ()

    lcd.display(false).expect("display"); // Display on/off, (on) → ()
    sleep(Duration::from_millis(800));
    lcd.display(true).expect("display"); // Display on/off, (on) → ()
    lcd.reset_by_instruction().expect("reset"); // Initialisation by instruction, () → () — datasheet Table 9
    let (busy, address) = lcd.read_busy().expect("read_busy"); // Busy flag and address counter, () → (bool, u8)
    println!("{} {}", busy, address); // needs a bus that can read
}
