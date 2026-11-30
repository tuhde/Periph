use linux_embedded_hal::I2cdev;
use periph::chips::rtc::{Mcp7940nDateTime, Mcp7940nMinimal};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut rtc = Mcp7940nMinimal::new(dev, 0x6F).expect("init MCP7940N"); // Create MCP7940N driver, (i2c, addr=0x6F)
    let start = Mcp7940nDateTime { year: 2027, month: 1, day: 1, weekday: 5, hour: 12, minute: 0, second: 0 };
    rtc.set_datetime(start).expect("set_datetime");             // Write date/time and start the oscillator, (DateTime) → ()

    for _ in 0..10 {
        let dt = rtc.get_datetime().expect("get_datetime");     // Read date/time, () → DateTime
        println!("{:04}-{:02}-{:02} {:02}:{:02}:{:02} weekday {}",
                 dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, dt.weekday);
        std::thread::sleep(std::time::Duration::from_secs(1));
    }
}
