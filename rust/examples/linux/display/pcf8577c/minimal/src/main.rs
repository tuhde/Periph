//! PCF8577C minimal example — Linux host.
//!
//! Constructs the driver with the defaults (direct drive, bank A, all segments off) and
//! lights S1…S32 one after the other.

use linux_embedded_hal::I2cdev;
use periph::chips::display::{Pcf8577cMinimal, PCF8577C_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let i2c = I2cdev::new(format!("/dev/i2c-{}", bus)).expect("open i2c bus");
    let ms = |n: u64| sleep(Duration::from_millis(n));

    let mut lcd = Pcf8577cMinimal::new(i2c, PCF8577C_I2C_ADDRESS).expect("init PCF8577C"); // Create PCF8577C driver, (i2c, addr=0x3A) → Result<Pcf8577cMinimal>

    for s in 1..=32u8 {
        lcd.set_segment(s, true).unwrap();  // Set segment, (segment 1–32, on=true) → Result<()>
        ms(100);
        lcd.set_segment(s, false).unwrap();  // Set segment, (segment 1–32, on=true) → Result<()>
    }
    lcd.clear().unwrap();                   // Clear display, () → Result<()>
}
