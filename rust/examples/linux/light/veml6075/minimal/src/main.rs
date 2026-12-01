// Minimal example: read UVA, UVB and the UV index once a second
// (100 ms integration, normal dynamic, continuous mode).

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{Veml6075Minimal, VEML6075_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Veml6075Minimal::new(dev, Delay, VEML6075_I2C_ADDRESS);  // Create VEML6075 driver, (i2c, delay, addr=0x10)
    sensor.init().expect("init");                                           // Run initialization sequence, () → () (checks ID, 100 ms, continuous)

    for _ in 0..20 {
        let r = sensor.read().expect("read");                               // Read UV, () → Veml6075Reading {uva, uvb, uv_index}
        println!("UVA {}  UVB {}  UV index {:.2}", r.uva, r.uvb, r.uv_index);
        sleep(Duration::from_millis(1000));
    }
}
