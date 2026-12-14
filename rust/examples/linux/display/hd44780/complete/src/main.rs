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
    // Other links:
    //   I2cCharLcd::new(dev, Delay, 0x3E)                      AiP31068 / RW1063 (0x3C..0x3F)
    //   ParallelCharLcd::new(rs, e, [d4, d5, d6, d7], bl, Delay)   4-bit GPIO, R/W tied to GND
    let link = Pcf8574CharLcd::new(dev, Delay, addr); // Create backpack link, (i2c, delay, addr=0x27)
    let mut lcd = Hd44780Full::new(link, 16, 2, Rom::A00, false).expect("init HD44780"); // Create HD44780 driver, (bus, columns=16, rows=2, rom=A00, tall_font=false) → Result
    let pause = |ms| sleep(Duration::from_millis(ms));

    lcd.clear().expect("clear"); // Clear display, () → ()
    // spaces to all DDRAM, cursor to (0, 0) (5 ms)
    lcd.print_at(0, 0, "Complete example").expect("print"); // Write text, (col, row, text) → ()
    // mapped to the ROM variant, one cell per code point
    lcd.set_cursor(0, 1).expect("cursor"); // Move cursor, (col, row) → ()
    // out-of-range positions are ignored
    lcd.write("21°C 4.7µF").expect("write"); // Write text at the cursor, (text) → ()
    // degree and micro signs exist in the A00 ROM
    lcd.write_char(0xF4).expect("write"); // Write raw character code, (code) → ()
    // 0xF4 is the ohm sign in A00
    pause(2000);

    lcd.cursor(true, true).expect("cursor"); // Cursor, (on, blink) → ()
    // underline cursor plus blinking block
    pause(2000);
    lcd.cursor(false, false).expect("cursor"); // Cursor, (on, blink) → ()

    let heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    lcd.create_char(0, &heart).expect("glyph"); // Define user character, (index 0..7, rows[8]) → ()
    // 8 rows of 5 bits into CGRAM, DDRAM address restored
    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.write("I ").expect("write"); // Write text at the cursor, (text) → ()
    lcd.write_char(0).expect("write"); // Write raw character code, (code) → ()
    // codes 0..7 show the CGRAM characters
    pause(2000);

    lcd.home().expect("home"); // Return home, () → ()
    // address 0 and display shift undone, DDRAM kept
    lcd.shift_cursor(true).expect("shift"); // Move cursor, (right) → ()
    // one cell without writing
    lcd.set_ddram_address(16).expect("address"); // Raw DDRAM address, (address 0x00..0x7F) → ()
    // first cell right of the visible window
    lcd.write("hidden text").expect("write"); // Write text at the cursor, (text) → ()
    for _ in 0..16 {
        lcd.shift_display(false).expect("shift"); // Shift display, (right) → ()
        // scrolls every row, DDRAM unchanged
        pause(200);
    }
    lcd.home().expect("home"); // Return home, () → ()

    lcd.set_entry_mode(false, false).expect("entry"); // Entry mode, (increment, shift) → ()
    // the cursor now moves left after each character
    lcd.print_at(15, 1, "desrever").expect("print"); // Write text, (col, row, text) → ()
    lcd.set_entry_mode(true, false).expect("entry"); // Entry mode, (increment, shift) → ()
    pause(2000);

    lcd.send_command(0x0C).expect("command"); // Raw instruction, (value) → ()
    // display on, cursor off; bypasses address tracking
    lcd.set_cursor(0, 0).expect("cursor"); // Move cursor, (col, row) → ()
    lcd.send_data(0x2A).expect("data"); // Raw data byte, (value) → ()
    // writes '*' at the cursor
    pause(1000);

    lcd.display(false).expect("display"); // Display on/off, (on) → ()
    // DDRAM content is kept
    pause(800);
    lcd.display(true).expect("display"); // Display on/off, (on) → ()
    lcd.backlight(false).expect("backlight"); // Backlight, (on) → ()
    pause(800);
    lcd.backlight(true).expect("backlight"); // Backlight, (on) → ()
}
