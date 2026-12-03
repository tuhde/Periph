use linux_embedded_hal::I2cdev;
use periph::chips::temperature::{Mlx90614Minimal, MLX90614_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

// The MLX90614 is an SMBus part: run the I²C bus at 100 kHz or less.
fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Mlx90614Minimal::new(dev, MLX90614_I2C_ADDRESS); // Create MLX90614 driver, (i2c, addr=0x5A)

    loop {
        let t = sensor.read_object_temperature().expect("read_object_temperature"); // Read object temperature, () → f32 °C
        println!("{:.2} °C", t);
        sleep(Duration::from_secs(1));
    }
}
