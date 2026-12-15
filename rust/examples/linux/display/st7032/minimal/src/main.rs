// Blank or solid display? Check contrast (set_contrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
use std::thread::sleep;
use std::time::Duration;

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::St7032Minimal;
use periph::connection::charlcd::I2cCharLcd;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3E);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let link = I2cCharLcd::new(dev, Delay, addr); // Create I2C character LCD link, (i2c, delay, addr=0x3E)
    let mut lcd = St7032Minimal::new(link).expect("init ST7032"); // Create ST7032 driver, (bus) → Result

    lcd.print_at(0, 0, "Hello, world!").expect("print"); // Write text, (col, row, text) → ()
    for seconds in 0..10 {
        lcd.print_at(0, 1, &format!("Uptime {} s", seconds)).expect("print"); // Write text, (col, row, text) → ()
        sleep(Duration::from_secs(1));
    }
}
