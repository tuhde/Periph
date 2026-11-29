// Minimal example: read proximity and ambient light five times a second
// (ALS 80 ms, PS 16 bit, duty 1/160, 50 mA IRED).

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{Vcnl4040Minimal, VCNL4040_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Vcnl4040Minimal::new(dev, Delay, VCNL4040_I2C_ADDRESS);  // Create VCNL4040 driver, (i2c, delay, addr=0x60)
    sensor.init().expect("init");                                           // Run initialization sequence, () → () (checks ID, powers on ALS and PS)

    for _ in 0..50 {
        let proximity = sensor.read_proximity().expect("proximity");        // Read proximity, () → u16 counts
        let lux = sensor.read_lux().expect("lux");                          // Read ambient light, () → f32 lux
        println!("proximity {}  {:.1} lx", proximity, lux);
        sleep(Duration::from_millis(200));
    }
}
