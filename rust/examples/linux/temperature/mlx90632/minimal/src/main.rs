use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Mlx90632Minimal, MLX90632_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

// The MLX90632 uses 16-bit register addresses; the driver builds them itself.
fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;
    let mut sensor = Mlx90632Minimal::new(dev, MLX90632_I2C_ADDRESS); // Create MLX90632 driver, (i2c, addr=0x3A)
    sensor.init(&mut delay).expect("init");                           // Read calibration, (delay) → Result<()>

    loop {
        let (obj, amb) = sensor.read(&mut delay).expect("read");       // Read temperatures, (delay) → Result<(object °C, ambient °C)>
        println!("object {:.2} °C  ambient {:.2} °C", obj, amb);
        sleep(Duration::from_secs(1));
    }
}
