//! PCF8566 minimal example — Linux host.
//!
//! Constructs the driver with the defaults (1:4 multiplex, 1/3 bias, display
//! enabled, RAM cleared) and shows a four-digit counter once per second.

use linux_embedded_hal::I2cdev;
use periph::chips::display::{Pcf8566Minimal, PCF8566_I2C_ADDRESS, PCF8566_SEVEN_SEG};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let i2c = I2cdev::new(format!("/dev/i2c-{}", bus)).expect("open i2c bus");
    let ms = |n: u64| sleep(Duration::from_millis(n));

    let mut lcd = Pcf8566Minimal::new(i2c, PCF8566_I2C_ADDRESS).expect("init PCF8566"); // Create PCF8566 driver, (i2c, addr=0x3E) → Result<Pcf8566Minimal>

    for n in 0..20u32 {
        let mut v = n;
        for pos in (0..4u8).rev() {
            lcd.set_digit_7seg(pos, PCF8566_SEVEN_SEG[(v % 10) as usize]).expect("write digit"); // Write one digit, (position 0–11, segments) → Result<()>
            v /= 10;
        }
        println!("{}", n);
        ms(1000);
    }
}
