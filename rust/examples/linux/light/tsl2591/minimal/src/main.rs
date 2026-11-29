// Minimal example: read the illuminance once a second (medium gain ≈ 25×, 100 ms, continuous).

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{Tsl2591Minimal, TSL2591_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Tsl2591Minimal::new(dev, Delay, TSL2591_I2C_ADDRESS);  // Create TSL2591 driver, (i2c, delay, addr=0x29)
    sensor.init().expect("init");                                          // Run initialization sequence, () → () (checks ID, waits for AVALID)

    for _ in 0..10 {
        println!("{:.2} lx", sensor.read().expect("lux"));                 // Read illuminance, () → f32 lux
        sleep(Duration::from_secs(1));
    }
}
