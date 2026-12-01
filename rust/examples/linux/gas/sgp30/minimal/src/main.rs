//! Minimal example for the SGP30 — print CO₂eq and TVOC once per second.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sgp30Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x58);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SGP30 driver, (i2c, delay, addr=0x58) → Sgp30Minimal
    let mut chip = Sgp30Minimal::new(bus, delay, addr);
    // Read serial ID, Init_air_quality, () → Result<()>
    chip.init().expect("init");

    loop {
        // Measure air quality, () → Result<Measurement {co2eq_ppm ppm, tvoc_ppb ppb}>
        match chip.read() {
            Ok(m) => println!("CO2eq {} ppm  TVOC {} ppb", m.co2eq_ppm, m.tvoc_ppb),
            Err(e) => println!("read failed: {:?}", e),
        }
        sleep_ms!(1000);
    }
}
