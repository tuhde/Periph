//! Minimal example for the SPS30 — print the four mass concentrations once per second.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sps30Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x69);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SPS30 driver, (i2c, delay, addr=0x69) → Sps30Minimal
    let mut chip = Sps30Minimal::new(bus, delay, addr);
    // Read article code, start measurement, () → Result<()>
    chip.init().expect("init");

    loop {
        // Wait for next sample, () → Result<Mass {pm1_0, pm2_5, pm4_0, pm10} µg/m³>
        match chip.read() {
            Ok(m) => println!("PM1.0 {:.1}  PM2.5 {:.1}  PM4.0 {:.1}  PM10 {:.1} ug/m3", m.pm1_0, m.pm2_5, m.pm4_0, m.pm10),
            Err(e) => println!("read failed: {:?}", e),
        }
    }
}
