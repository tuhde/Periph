//! Minimal example for the AK8975 — print the magnetic field in µT five times per second.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::magnetometer::Ak8975Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x0C);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create AK8975 driver, (i2c, delay, addr=0x0C) → Ak8975Minimal
    let mut chip = Ak8975Minimal::new(bus, delay, addr);
    // Check WIA, read the fuse-ROM sensitivity, () → Result<()>
    chip.init().expect("init");

    loop {
        // Measure magnetic field, () → Result<(x, y, z)> µT
        match chip.read_field() {
            Ok((x, y, z)) => println!("X={:.1} uT  Y={:.1} uT  Z={:.1} uT", x, y, z),
            Err(e) => println!("read failed: {:?}", e),
        }
        sleep_ms!(200);
    }
}
