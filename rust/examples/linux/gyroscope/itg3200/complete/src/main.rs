use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gyroscope::{Itg3200Full, ITG3200_I2C_ADDRESS, ITG3200_SOURCE_DATA_READY};

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create ITG3200 Full driver, (i2c, addr=0x68, delay) → Result; writes the defaults
    let mut gyro = Itg3200Full::new(dev, ITG3200_I2C_ADDRESS, Delay).expect("init ITG3200");

    println!("WHO_AM_I 0x{:02X}", gyro.who_am_i().expect("who_am_i")); // Read WHO_AM_I, () → u8
    println!("rates {:?}", gyro.read_gyro().expect("read_gyro")); // Read angular rates, () → (f32, f32, f32) °/s
    println!("raw {:?}", gyro.read_raw().expect("read_raw")); // Read raw counts, () → (i16, i16, i16)
    println!("temperature {:.1} °C", gyro.read_temperature().expect("temp")); // Read temperature, () → f32 °C
    println!("all {:?}", gyro.read_all().expect("read_all")); // Read all, () → (°C, (x, y, z))

    gyro.set_sample_rate(100.0).expect("set_sample_rate"); // Set sample rate, (hz) → Result
    println!("rate {}", gyro.get_sample_rate()); // Read sample rate, () → f32 Hz
    gyro.set_dlpf(42).expect("set_dlpf"); // Set low-pass bandwidth, (bandwidth_hz) → Result; keeps the output rate
    gyro.set_clock_source(1).expect("set_clock_source"); // Set clock source, (source) → Result; 1 = PLL X gyro

    gyro.set_standby(false, false, true).expect("standby"); // Set axis standby, (x, y, z) → Result
    gyro.set_standby(false, false, false).expect("standby");
    gyro.sleep().expect("sleep"); // Enter sleep mode, () → Result
    gyro.wake().expect("wake"); // Leave sleep mode, () → Result

    println!("offset {:?}", gyro.calibrate(100).expect("calibrate")); // Calibrate, (samples) → (f32, f32, f32) °/s; keep still
    gyro.set_offset(0.0, 0.0, 0.0); // Set offset, (x, y, z)
    println!("offset {:?}", gyro.get_offset()); // Read offset, () → (f32, f32, f32)

    gyro.configure_interrupt(false, false, true, true).expect("configure_interrupt"); // Configure INT pin, (active_low, open_drain, latch, any_read_clear)
    gyro.enable_interrupt(ITG3200_SOURCE_DATA_READY).expect("enable"); // Enable source, (source) → Result
    println!("status {}", gyro.poll_interrupt().expect("poll")); // Read INT_STATUS, () → u8
    gyro.disable_interrupt(ITG3200_SOURCE_DATA_READY).expect("disable"); // Disable source, (source) → Result

    gyro.reset().expect("reset"); // Reset, () → Result; waits 50 ms and re-applies the defaults
}
