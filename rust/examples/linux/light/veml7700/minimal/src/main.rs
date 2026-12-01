// Minimal example: read the illuminance once a second
// (gain ×1, 100 ms integration time, power saving off).

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{Veml7700Minimal, VEML7700_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Veml7700Minimal::new(dev, Delay, VEML7700_I2C_ADDRESS);  // Create VEML7700 driver, (i2c, delay, addr=0x10)
    sensor.init().expect("init");                                           // Run initialization sequence, () → () (checks ID, gain ×1, 100 ms, on)

    for _ in 0..20 {
        let lux = sensor.read_lux().expect("read");                         // Read illuminance, () → f32 lx
        println!("{:.2} lx", lux);
        sleep(Duration::from_millis(1000));
    }
}
