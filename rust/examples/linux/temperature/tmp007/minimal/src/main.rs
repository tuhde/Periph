use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Tmp007Minimal, TMP007_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create TMP007 driver, (i2c, addr=0x40, delay) → Result; checks the device ID
    let mut sensor = Tmp007Minimal::new(dev, TMP007_I2C_ADDRESS, Delay).expect("init TMP007");

    for _ in 0..60 {
        let obj = sensor.object_temperature().expect("object_temperature"); // Read object temperature, () → f32 °C
        let die = sensor.die_temperature().expect("die_temperature");       // Read die temperature, () → f32 °C
        println!("object {:.2} °C, die {:.2} °C", obj, die);
        sleep(Duration::from_secs(1));
    }
}
