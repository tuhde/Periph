use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gyroscope::FXAS21002CMinimal;
use periph::connection::Connection;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x20);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create FXAS21002C driver, (connection, addr=0x20, delay) → Result
    let mut gyro = FXAS21002CMinimal::new(Connection::new(dev), addr, Delay).expect("init FXAS21002C");

    loop {
        // Read angular rate, () → Result<(f32, f32, f32)> rad/s
        let (x, y, z) = gyro.gyro().expect("read gyro");
        println!("x={:.3} y={:.3} z={:.3} rad/s", x, y, z);
        std::thread::sleep(std::time::Duration::from_millis(100));
    }
}
