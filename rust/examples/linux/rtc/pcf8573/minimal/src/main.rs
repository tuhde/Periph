use linux_embedded_hal::I2cdev;
use periph::chips::rtc::Pcf8573Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Pcf8573Minimal::new(dev, 0x68); // Create PCF8573 driver, (i2c, addr=0x68)

    for _ in 0..10 {
        let t = rtc.get_time().expect("get_time"); // Read the clock, () → Time {month, day, hour, minute}
        println!("{:02}-{:02} {:02}:{:02}", t.month, t.day, t.hour, t.minute);
        std::thread::sleep(std::time::Duration::from_secs(1));
    }
}
