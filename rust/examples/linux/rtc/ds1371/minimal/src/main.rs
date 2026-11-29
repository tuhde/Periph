use linux_embedded_hal::I2cdev;
use periph::chips::rtc::Ds1371Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Ds1371Minimal::new(dev, 0x68).expect("init DS1371"); // Create DS1371 driver, (i2c, addr=0x68)

    for _ in 0..10 {
        let seconds = rtc.get_seconds().expect("get_seconds"); // Read 32-bit counter, () → u32 s since 1970-01-01 UTC
        let dt = rtc.get_datetime().expect("get_datetime");    // Read UTC date/time, () → DateTime
        println!("{}  {:04}-{:02}-{:02}T{:02}:{:02}:{:02}Z",
                 seconds, dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second);
        std::thread::sleep(std::time::Duration::from_secs(1));
    }
}
