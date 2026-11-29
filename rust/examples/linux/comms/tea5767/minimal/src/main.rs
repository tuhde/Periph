use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::comms::TEA5767Minimal;
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x60);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut fm = TEA5767Minimal::new(dev, Delay, addr, 100.0).expect("init TEA5767");   // Create TEA5767 driver, (i2c, delay, addr, frequency_mhz=100.0 MHz)

    loop {
        match fm.seek(true).expect("seek") {                   // Seek next station, (up=true) → Option<f32> MHz
            Some(freq) => println!("{:.2} MHz", freq),
            None => fm.set_frequency(87.5).expect("tune"),     // Tune to frequency, (frequency_mhz MHz)
        }
        sleep(Duration::from_millis(3000));
    }
}
