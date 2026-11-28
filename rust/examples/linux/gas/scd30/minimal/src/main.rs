//! Minimal example for the SCD30 — print CO₂, temperature and humidity every sample.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Scd30Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x61);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SCD30 driver, (i2c, delay, addr=0x61) → Scd30Minimal
    let mut chip = Scd30Minimal::new(bus, delay, addr);
    // Read firmware/interval, start measuring, () → Result<()>
    chip.init().expect("init");

    loop {
        // Wait for the next sample, () → Result<Measurement {co2_ppm ppm, temperature_c °C, humidity_rh %RH}>
        match chip.read() {
            Ok(m) => println!("CO2 {:.0} ppm  {:.2} C  {:.1} %RH", m.co2_ppm, m.temperature_c, m.humidity_rh),
            Err(e) => println!("read failed: {:?}", e),
        }
    }
}
