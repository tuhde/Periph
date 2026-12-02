//! Minimal example for the SGP40 — print the raw signal and the VOC Index once per second.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sgp40Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x59);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SGP40 driver, (i2c, delay, addr=0x59) → Sgp40Minimal
    let mut chip = Sgp40Minimal::new(bus, delay, addr);
    // Read serial number, () → Result<()>
    chip.init().expect("init");

    loop {
        // Measure VOC signal, () → Result<Measurement {voc_raw ticks, voc_index}>
        match chip.read() {
            Ok(m) => println!("raw {}  VOC index {}", m.voc_raw, m.voc_index),
            Err(e) => println!("read failed: {:?}", e),
        }
        sleep_ms!(1000);
    }
}
