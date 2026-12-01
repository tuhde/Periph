// Minimal example: walk one lit segment across COM0 with the defaults
// (1/8 duty, 1/4 bias, 80 Hz, EVR 0, RAM cleared, display on), then clear.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::{Bu9796Minimal, BU9796_I2C_ADDRESS, BU9796_SEGMENTS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut lcd = Bu9796Minimal::new(dev, Delay, BU9796_I2C_ADDRESS);       // Create BU9796 driver, (i2c, delay, addr=0x3E)
    lcd.init().expect("init");                                              // Run start sequence, () → ()

    for seg in 0..BU9796_SEGMENTS as u8 {
        lcd.set_segment(seg, 0, true).expect("segment");                    // Set one segment, (seg 0–14, com 0–7, on) → ()
        println!("segment {} on", seg);
        sleep(Duration::from_millis(200));
    }
    lcd.clear().expect("clear");                                            // Clear all segments, () → ()
}
