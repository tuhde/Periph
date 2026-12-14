// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
use std::thread::sleep;
use std::time::Duration;

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::hd44780::Rom;
use periph::chips::display::Hd44780Minimal;
use periph::connection::charlcd::Pcf8574CharLcd;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x27);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let link = Pcf8574CharLcd::new(dev, Delay, addr); // Create backpack link, (i2c, delay, addr=0x27)
    let mut lcd = Hd44780Minimal::new(link, 16, 2, Rom::A00).expect("init HD44780"); // Create HD44780 driver, (bus, columns=16, rows=2, rom=A00) → Result

    lcd.print_at(0, 0, "Hello, world!").expect("print"); // Write text, (col, row, text) → ()
    for seconds in 0..10 {
        lcd.print_at(0, 1, &format!("Uptime {} s", seconds)).expect("print"); // Write text, (col, row, text) → ()
        sleep(Duration::from_secs(1));
    }
}
