// Demo: daylight logger. Prints the ID, then once per second for 30 s the
// auto-ranged lux and the WHITE count with the selected gain and integration
// time; sets a threshold window around the current value with persistence 4
// and prints the threshold flags while you cover and uncover the sensor;
// finally shows the slow refresh of power-saving mode 4 and shuts down.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{Veml7700Full, VEML7700_FLAG_HIGH, VEML7700_FLAG_LOW, VEML7700_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Veml7700Full::new(dev, Delay, VEML7700_I2C_ADDRESS);   // Create VEML7700 Full driver, (i2c, delay, addr=0x10)
    sensor.init().expect("init");                                           // Run initialization sequence, () → ()
    println!("ID 0x{:04X}", sensor.read_id().unwrap());                     // Read the ID register, () → u16

    // --- Daylight logger ---
    // auto_range() picks the gain and integration time that keep the count in
    // 1000–30000, so the same code works from a dark room to direct sunlight.
    for _ in 0..30 {
        let lux = sensor.auto_range().unwrap();                             // Auto range, () → f32 lx
        let white = sensor.read_white().unwrap();                           // Read WHITE count, () → u16
        println!("{:10.2} lx  white {:5}  gain x{}  {} ms", lux, white,
                 sensor.get_gain(),                                         // Gain, () → f32
                 sensor.get_integration_time());                            // Integration time, () → u16 ms
        sleep(Duration::from_millis(1000));
    }

    // --- Threshold window ---
    // The VEML7700 has no interrupt pin: crossing the window sets flags in
    // ALS_INT, which the driver polls. Persistence 4 ignores brief flickers.
    let raw = sensor.read_raw().unwrap();                                   // Read ALS count, () → u16
    sensor.set_thresholds(raw / 2, raw.saturating_mul(2)).unwrap();         // Threshold window, (low, high) → ()
    sensor.set_persistence(4).unwrap();                                     // Persistence, (count) → ()
    sensor.enable_threshold_flags(true).unwrap();                           // Threshold flags, (enable) → ()
    let (low, high) = sensor.get_thresholds().unwrap();                     // Threshold window, () → (u16, u16)
    println!("window {}..{} counts: cover and uncover the sensor", low, high);
    for _ in 0..20 {
        let flags = sensor.read_interrupt_flags().unwrap();                 // Threshold flags, () → u16
        let state = if flags & VEML7700_FLAG_LOW != 0 {
            "below"
        } else if flags & VEML7700_FLAG_HIGH != 0 {
            "above"
        } else {
            "inside"
        };
        println!("count {:5}  flags 0x{:04X}  {}", sensor.read_raw().unwrap(), flags, state);
        sleep(Duration::from_millis(500));
    }
    sensor.enable_threshold_flags(false).unwrap();

    // --- Power saving ---
    // Mode 4 refreshes the result only every few seconds and draws a few µA.
    sensor.set_power_saving(4, true).unwrap();                              // Power saving, (mode, enable) → ()
    println!("power-saving mode 4: the value updates every few seconds");
    for _ in 0..10 {
        println!("{:.2} lx", sensor.read_lux().unwrap());                   // Read illuminance, () → f32 lx
        sleep(Duration::from_millis(1000));
    }
    sensor.set_power_saving(4, false).unwrap();

    // --- Shutdown ---
    // In shutdown the sensor draws 0.5 µA and keeps the last value readable.
    sensor.shutdown().unwrap();                                             // Shut down, () → ()
    println!("shut down, last value {:.2} lx", sensor.read_lux().unwrap());
}
