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
    let link = I2cCharLcd::new(dev, Delay, addr); // Create I2C character LCD link, (i2c, delay, addr=0x3E)
    let mut lcd = St7032Full::new(link, 2, 16, Supply::V3_3, None).expect("init ST7032"); // Create ST7032 driver, (bus, lines=2, columns=16, supply=V3_3, contrast=None) → Result
    let pause = |ms| sleep(Duration::from_millis(ms));

    lcd.clear().expect("clear"); // Clear display, () → ()
    // spaces to all DDRAM, cursor to (0, 0) (2 ms)
    lcd.print_at(0, 0, "Complete example").expect("print"); // Write text, (col, row, text) → ()
    // ASCII 0x20..0x7D, anything else becomes '?'
    lcd.set_cursor(0, 1).expect("cursor"); // Move cursor, (col, row) → ()
    // out-of-range positions are ignored
    lcd.write("Cursor + blink").expect("write"); // Write text at the cursor, (text) → ()
    lcd.cursor(true, true).expect("cursor"); // Cursor, (on, blink) → ()
    // underline cursor plus blinking block
    pause(2000);
    lcd.cursor(false, false).expect("cursor"); // Cursor, (on, blink) → ()

    let heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    lcd.create_char(0, &heart).expect("char"); // Define user character, (index 0..7, rows[8]) → ()
    // 8 rows of 5 bits into CGRAM, DDRAM address restored
    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.write("I ").expect("write"); // Write text at the cursor, (text) → ()
    lcd.write_char(0).expect("write"); // Write raw character code, (code) → ()
    // codes 0..7 show the CGRAM characters
    pause(2000);

    lcd.set_contrast(16).expect("contrast"); // Contrast, (value 0..63) → ()
    // table 1: Power byte + Contrast low byte
    pause(1000);
    lcd.set_contrast(56).expect("contrast"); // Contrast, (value 0..63) → ()
    pause(1000);
    lcd.set_contrast(40).expect("contrast"); // Contrast, (value 0..63) → ()
    // 40 is the 3.3 V preset
    lcd.set_booster(true).expect("booster"); // Voltage booster, (on) → ()
    lcd.set_follower(true, 4).expect("follower"); // Voltage follower, (on, ratio 0..7) → ()
    // 1 + Rb/Ra = 2
    lcd.set_bias(false).expect("bias"); // LCD bias, (quarter) → ()
    // false = 1/5 bias
    lcd.set_osc_frequency(4).expect("osc"); // Internal oscillator, (value 0..7) → ()
    // 4 = 183 Hz frame frequency (reset value)

    lcd.home().expect("home"); // Return home, () → ()
    // address 0 and display shift undone, DDRAM kept
    lcd.shift_cursor(true).expect("shift"); // Move cursor, (right) → ()
    // one cell without writing
    lcd.set_ddram_address(16).expect("ddram"); // Raw DDRAM address, (address 0x00..0x7F) → ()
    // first cell right of the visible window
    lcd.write("hidden text").expect("write"); // Write text at the cursor, (text) → ()
    for _ in 0..16 {
        lcd.shift_display(false).expect("shift"); // Shift display, (right) → ()
        // scrolls every row, DDRAM unchanged
        pause(200);
    }
    lcd.return_home().expect("home"); // Return home, () → ()

    lcd.set_entry_mode(false, false).expect("entry"); // Entry mode, (increment, shift) → ()
    // the cursor now moves left after each character
    lcd.print_at(15, 1, "desrever").expect("print"); // Write text, (col, row, text) → ()
    lcd.set_entry_mode(true, false).expect("entry"); // Entry mode, (increment, shift) → ()
    pause(2000);

    lcd.clear().expect("clear"); // Clear display, () → ()
    lcd.print_at(0, 0, "Double height").expect("print"); // Write text, (col, row, text) → ()
    lcd.set_double_height(true).expect("double height"); // Double height, (on) → ()
    // one line of 16 characters, only row 0 addressable
    pause(2000);
    lcd.set_double_height(false).expect("double height"); // Double height, (on) → ()

    lcd.icon(true).expect("icon"); // ICON display, (on) → ()
    // the reference module has no icons
    lcd.write_icon(0, 0x10).expect("icon ram"); // Write ICON RAM, (address 0..15, value) → ()
    lcd.icon(false).expect("icon"); // ICON display, (on) → ()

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
}
