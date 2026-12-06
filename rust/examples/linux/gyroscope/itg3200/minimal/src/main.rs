use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gyroscope::{Itg3200Minimal, ITG3200_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create ITG3200 driver, (i2c, addr=0x68, delay) → Result; writes the defaults
    let mut gyro = Itg3200Minimal::new(dev, ITG3200_I2C_ADDRESS, Delay).expect("init ITG3200");

    loop {
        let (x, y, z) = gyro.read_gyro().expect("read_gyro"); // Read angular rates, () → (f32, f32, f32) °/s
        println!("x={:.2} y={:.2} z={:.2} °/s", x, y, z);
        sleep(Duration::from_millis(100));
    }
}
