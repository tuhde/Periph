use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::rtc::Max31341Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Max31341Minimal::new(dev, Delay, 0x69).expect("init MAX31341"); // Create MAX31341 driver, (i2c, delay, addr=0x69)

    for _ in 0..10 {
        let dt = rtc.get_datetime().expect("get_datetime");     // Read date/time, () → DateTime
        println!("{:04}-{:02}-{:02} {:02}:{:02}:{:02} weekday {}",
                 dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, dt.weekday);
        std::thread::sleep(std::time::Duration::from_secs(1));
    }
}
