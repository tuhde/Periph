//! Minimal example for the VEML6070 — measure the illuminance once per second.

use linux_embedded_hal::I2cdev;
use periph::chips::light::VEML6070Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis(($n) as u64)) }; }

    // Create VEML6070 driver, (i2c) → VEML6070Minimal; uses addresses 0x38 and 0x39
    let mut chip = VEML6070Minimal::new(i2c);
    // Start at 1T, ACK off, () → Result<()>
    chip.init().expect("init");

    loop {
        sleep_ms!(200); // at least one refresh time (125 ms at RSET 300 kΩ)
        // Read UVA, () → Result<u16 steps>
        let steps = chip.read_uva().expect("read");
        println!("UVA {} steps", steps);
    }
}
