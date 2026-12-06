//! Demo: turn-rate and heading integrator — calibrates at rest, integrates the
//! Z rate at 100 Hz for 10 s, compares the noise at three low-pass settings,
//! reads the data-ready flag, then sleeps/wakes and puts one axis in standby.
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gyroscope::{Itg3200Full, ITG3200_I2C_ADDRESS, ITG3200_SOURCE_DATA_READY};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // Create ITG3200 Full driver, (i2c, addr=0x68, delay) → Result
    let mut gyro = Itg3200Full::new(dev, ITG3200_I2C_ADDRESS, Delay).expect("init ITG3200");

    println!("WHO_AM_I 0x{:02X}", gyro.who_am_i().expect("who_am_i")); // Read WHO_AM_I, () → u8
    println!("Keep the board still: calibrating...");
    sleep(Duration::from_millis(500));
    println!("offset {:?}", gyro.calibrate(100).expect("calibrate")); // Calibrate, (samples) → (f32, f32, f32) °/s

    gyro.set_sample_rate(100.0).expect("set_sample_rate"); // Set sample rate, (hz) → Result
    println!("Rotate the board about Z for 10 s");
    let mut heading = 0.0f32;
    for _ in 0..1000 {
        heading += gyro.read_gyro().expect("read_gyro").2 * 0.01; // Read angular rates, () → (x, y, z) °/s
        sleep(Duration::from_millis(10));
    }
    println!("heading change {:.1} °", heading);

    for bandwidth in [256u16, 42, 5] {
        gyro.set_dlpf(bandwidth).expect("set_dlpf"); // Set low-pass bandwidth, (bandwidth_hz) → Result
        sleep(Duration::from_millis(50));
        let mut s = [0f32; 100];
        for v in s.iter_mut() {
            *v = gyro.read_gyro().expect("read_gyro").2;
            sleep(Duration::from_millis(10));
        }
        let mean = s.iter().sum::<f32>() / 100.0;
        let sigma = (s.iter().map(|v| (v - mean) * (v - mean)).sum::<f32>() / 100.0).sqrt();
        println!("{} Hz low-pass: noise {:.3} °/s", bandwidth, sigma);
    }

    println!("temperature {:.1} °C", gyro.read_temperature().expect("temp")); // Read temperature, () → f32 °C

    gyro.configure_interrupt(false, false, true, true).expect("configure_interrupt"); // Configure INT pin, (active_low, open_drain, latch, any_read_clear)
    gyro.enable_interrupt(ITG3200_SOURCE_DATA_READY).expect("enable"); // Enable source, (source) → Result
    let mut ready = 0;
    for _ in 0..100 {
        if gyro.poll_interrupt().expect("poll") & ITG3200_SOURCE_DATA_READY != 0 { // Read INT_STATUS, () → u8
            ready += 1;
        }
        sleep(Duration::from_millis(10));
    }
    println!("data-ready flags in 1 s: {}", ready);
    gyro.disable_interrupt(ITG3200_SOURCE_DATA_READY).expect("disable"); // Disable source, (source) → Result

    gyro.sleep().expect("sleep"); // Enter sleep mode, () → Result
    sleep(Duration::from_millis(500));
    gyro.wake().expect("wake"); // Leave sleep mode, () → Result
    gyro.set_standby(true, false, false).expect("standby"); // Set axis standby, (x, y, z) → Result
    sleep(Duration::from_millis(500));
    gyro.set_standby(false, false, false).expect("standby");
    println!("raw {:?}", gyro.read_raw().expect("read_raw")); // Read raw counts, () → (i16, i16, i16)
    gyro.reset().expect("reset"); // Reset, () → Result
}
